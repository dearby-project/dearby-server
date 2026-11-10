package io.wid.dearby.adaptor.sociallink.github

import io.wid.dearby.application.profile.required.GitHubContribution
import io.wid.dearby.application.profile.required.GitHubContributionCounter
import io.wid.dearby.application.profile.required.GitHubRepositoryImporter
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode
import java.time.Duration
import java.time.Instant

// GitHub 저장소에서 연결한 계정이 한 기여 수(docs/api/profile.md "GitHub 기여 수", #84).
// 커밋 수: GET /repos/{owner}/{repo}/contributors(Metadata 읽기)를 쪽마다 넘기며 그 계정(id)의 contributions를 찾는다. 기본 브랜치 기준이다.
// 이슈·PR 수: GET /search/issues?q=repo:… author:… is:issue(와 is:pull-request)의 total_count. GitHub App 사용자 토큰은 둘을 한 쿼리에
// 섞지 못해 따로 부른다. Contents 권한이 필요한 커밋 목록 API는 쓰지 않는다.
// 인증: 먼저 공개 목록과 같은 OAuth 앱 자격(Basic)으로 부르고, 공개로 보이지 않으면(404) 그 사용자가 가져오기에서 쥐여 둔
// GitHub App 사용자 토큰(GitHubUserTokens)으로 다시 부른다. 꺼낸 토큰은 이 호출 끝에 폐기한다.
// 숫자를 얻지 못한 칸은 null로 두고 전체를 실패시키지 않는다. 토큰·저장소 이름·응답 본문은 로그에 남기지 않는다(상태 코드와 개수만)
@Component
class GitHubContributionClient(
    private val gitHubProperties: GitHubProperties,
    private val gitHubAppProperties: GitHubAppProperties,
    private val gitHubUserTokens: GitHubUserTokens,
    restClientBuilder: RestClient.Builder,
) : GitHubContributionCounter {

    private val log = LoggerFactory.getLogger(javaClass)
    private val http = restClientBuilder.defaultHeader(HttpHeaders.USER_AGENT, USER_AGENT).build()

    // OAuth 앱 자격으로 부른 검색의 시각(최근 SEARCH_WINDOW 안). 검색 한도는 자격마다라 이 서버의 모든 사용자가 나눠 쓴다
    private val appSearches = ArrayDeque<Instant>()

    override fun count(userId: UserId, gitHubAccountId: String, fullNames: List<String>): List<GitHubContribution> {
        if (!gitHubProperties.isConfigured()) {
            throw ServiceUnavailableException(
                "GitHub 연결을 지금 쓸 수 없습니다",
                "dearby.github client-id·client-secret·redirect-uris(GITHUB_*) missing",
                ServiceUnavailableException.PROVIDER_DISABLED,
            )
        }
        val counting = Counting(userId, gitHubAccountId, login(gitHubAccountId))
        try {
            return fullNames.map(counting::count).also { gitHubContributions ->
                log.info(
                    "GitHub contributions: {} repositories, {} import required, {} values missing, user token {}",
                    gitHubContributions.size,
                    gitHubContributions.count { it.importRequired },
                    gitHubContributions.sumOf {
                        listOf(it.commitCount, it.issueCount, it.pullRequestCount).count { n ->
                            n ==
                                null
                        }
                    },
                    if (counting.userToken != null) "used" else "not used",
                )
            }
        } finally {
            counting.userToken?.let(gitHubUserTokens::revoke)
        }
    }

    // 저장한 사용자 이름은 GitHub에서 바꿀 수 있어 바뀌지 않는 id로 지금 이름을 찾는다(공개 목록과 같다). 검색의 author:에 쓴다.
    // 이것만 전체 실패다: 이름이 없으면 이슈·PR을 하나도 셀 수 없다
    private fun login(gitHubAccountId: String): String =
        when (val response = get(appCredential, "/user/{id}", gitHubAccountId)) {
            is Response.Ok -> response.body?.path("login")?.takeIf {
                it.isString
            }?.stringValue()?.takeIf { it.isNotBlank() }
                ?: throw unavailable("GitHub /user/{id} without login")

            Response.NotFound -> throw NotFoundException(
                "연결한 GitHub 계정을 찾을 수 없습니다. 다시 연결해 주세요",
                "GitHub public API 404",
                ACCOUNT_NOT_FOUND,
            )

            Response.Limited -> throw TooManyRequestsException(
                "GitHub 요청이 많아 지금 불러올 수 없습니다. 잠시 뒤 다시 시도해 주세요",
                "GitHub public API rate limited",
                GitHubRepositoryImporter.RATE_LIMITED,
            )

            Response.Failed -> throw unavailable("GitHub /user/{id} failed")
        }

    // 요청 하나의 세기. 쥔 토큰은 공개로 보이지 않는 저장소를 처음 만났을 때 한 번만 꺼낸다(공개 저장소만 세면 토큰은 그대로 쥐고 있다).
    // 한도에 걸린 (자격, 종류)는 이 요청에서 더 부르지 않고 그 칸을 null로 둔다. DEADLINE이 지나면 남은 칸도 부르지 않는다
    private inner class Counting(
        private val userId: UserId,
        private val gitHubAccountId: String,
        private val login: String,
    ) {
        var userToken: String? = null
            private set
        private var userTokenTaken = false
        private val limited = HashSet<Pair<Credential, String>>()
        private val deadline = Instant.now() + DEADLINE

        fun count(fullName: String): GitHubContribution {
            var credential = appCredential
            var commitCount = commitCount(credential, fullName)
            if (commitCount == NOT_VISIBLE) {
                credential = userCredential()
                    ?: return GitHubContribution(fullName, null, null, null, importRequired = true)
                commitCount = commitCount(credential, fullName)
                if (commitCount == NOT_VISIBLE) {
                    return GitHubContribution(fullName, null, null, null, importRequired = true)
                }
            }
            return GitHubContribution(
                fullName = fullName,
                commitCount = commitCount,
                issueCount = searchCount(credential, fullName, "is:issue"),
                pullRequestCount = searchCount(credential, fullName, "is:pull-request"),
                importRequired = false,
            )
        }

        private fun userCredential(): Credential? {
            if (!userTokenTaken) {
                userTokenTaken = true
                userToken = gitHubUserTokens.take(userId, gitHubAccountId)
            }
            return userToken?.let { token -> Credential(gitHubAppProperties.apiBaseUrl) { it.setBearerAuth(token) } }
        }

        // 기여자 목록은 커밋 수가 많은 순서다. 그 계정이 나오면 그 수, 끝까지 없으면 0, 빈 저장소(204)도 0.
        // 첫 쪽이 404면 그 자격으로는 보이지 않는 저장소다(NOT_VISIBLE). MAX_CONTRIBUTOR_PAGES쪽 안에 끝나지 않거나 실패하면 null
        private fun commitCount(credential: Credential, fullName: String): Int? {
            val (owner, repository) = fullName.split('/', limit = 2)
            var commitCount: Int? = null
            var page = 1
            while (page in 1..MAX_CONTRIBUTOR_PAGES) {
                val response = call(credential, CORE) {
                    get(credential, CONTRIBUTORS_PATH, owner, repository, page)
                }
                val contributors = (response as? Response.Ok)?.body?.takeIf { it.isArray }
                val mine = contributors?.firstOrNull { it.path("id").asString("") == gitHubAccountId }
                commitCount = when {
                    response == Response.NotFound && page == 1 -> NOT_VISIBLE
                    response !is Response.Ok -> null
                    mine != null -> mine.path("contributions").takeIf(JsonNode::isIntegralNumber)?.asInt()
                    contributors == null || contributors.size() < PAGE_SIZE -> 0
                    else -> null
                }
                // 그 계정이 없는 꽉 찬 쪽일 때만 다음 쪽으로 간다
                val full = mine == null && contributors != null && contributors.size() == PAGE_SIZE
                page = if (full) page + 1 else 0
            }
            return commitCount
        }

        // 그 계정이 그 저장소에 작성한 이슈(또는 PR)의 수. 결과는 하나만 받고 total_count만 읽는다.
        // 볼 수 없는 저장소면 GitHub가 422를 준다(null). OAuth 앱 자격의 검색은 서버 전체의 분당 횟수 안에서만 부른다
        private fun searchCount(credential: Credential, fullName: String, kind: String): Int? {
            val response = call(credential, SEARCH) {
                if (credential === appCredential && !acquireAppSearch()) {
                    Response.Limited
                } else {
                    get(credential, "/search/issues?q={query}&per_page=1", "repo:$fullName author:$login $kind")
                }
            }
            return (response as? Response.Ok)?.body?.path("total_count")?.takeIf(JsonNode::isIntegralNumber)?.asInt()
        }

        private fun call(credential: Credential, kind: String, request: () -> Response): Response? {
            if (credential to kind in limited || Instant.now() >= deadline) return null
            return request().also { if (it == Response.Limited) limited += credential to kind }
        }
    }

    private fun acquireAppSearch(): Boolean = synchronized(appSearches) {
        val now = Instant.now()
        while (appSearches.isNotEmpty() && appSearches.first() + SEARCH_WINDOW <= now) appSearches.removeFirst()
        (appSearches.size < APP_SEARCHES_PER_WINDOW).also { if (it) appSearches.addLast(now) }
    }

    // 한도에 걸리면 GitHub는 403이나 429를 주고 x-ratelimit-remaining이 0이거나 retry-after가 있다(GitHubOAuthClient와 같다).
    // 204(빈 저장소)는 본문 없는 Ok다. 404 말고 다른 실패(401·403·422·5xx·네트워크)는 Failed
    private fun get(credential: Credential, path: String, vararg variables: Any): Response = try {
        val entity = http.get().uri(credential.apiBaseUrl + path, *variables)
            .headers(credential.authorize)
            .header(API_VERSION_HEADER, API_VERSION)
            .accept(GITHUB_JSON)
            .retrieve().toEntity(JsonNode::class.java)
        Response.Ok(entity.body)
    } catch (e: RestClientResponseException) {
        val status = e.statusCode.value()
        val headers = e.responseHeaders
        val limited = status in RATE_LIMIT_STATUSES &&
            (headers?.getFirst(RATE_LIMIT_REMAINING) == "0" || headers?.getFirst(HttpHeaders.RETRY_AFTER) != null)
        when {
            limited -> Response.Limited.also { log.warn("GitHub contributions API rate limited: status {}", status) }
            status == HttpStatus.NOT_FOUND.value() -> Response.NotFound
            else -> Response.Failed.also { log.warn("GitHub contributions API failed: status {}", status) }
        }
    } catch (e: RestClientException) {
        log.warn("GitHub contributions API failed: {}", e.javaClass.simpleName)
        Response.Failed
    }

    private fun unavailable(logMessage: String) =
        UpstreamFailedException("GitHub 기여 수를 지금 셀 수 없습니다. 잠시 뒤 다시 시도해 주세요", logMessage)

    // 어디에 어떤 인증으로 부르는지. 인스턴스로 가린다(=== 비교, HashSet 키)
    private class Credential(val apiBaseUrl: String, val authorize: (HttpHeaders) -> Unit)

    private val appCredential = Credential(gitHubProperties.apiBaseUrl) {
        it.setBasicAuth(gitHubProperties.clientId.orEmpty(), gitHubProperties.clientSecret.orEmpty())
    }

    private sealed interface Response {
        class Ok(val body: JsonNode?) : Response
        data object NotFound : Response
        data object Limited : Response
        data object Failed : Response
    }

    private companion object {
        const val USER_AGENT = "dearby-server"
        const val API_VERSION_HEADER = "X-GitHub-Api-Version"
        const val API_VERSION = "2026-03-10"
        val GITHUB_JSON = MediaType.parseMediaType("application/vnd.github+json")
        const val RATE_LIMIT_REMAINING = "x-ratelimit-remaining"
        val RATE_LIMIT_STATUSES = setOf(HttpStatus.FORBIDDEN.value(), HttpStatus.TOO_MANY_REQUESTS.value())
        const val ACCOUNT_NOT_FOUND = "GITHUB_ACCOUNT_NOT_FOUND"

        const val PAGE_SIZE = 100 // per_page의 최대값
        const val CONTRIBUTORS_PATH = "/repos/{owner}/{repo}/contributors?per_page=$PAGE_SIZE&page={page}"

        // 기여자 목록은 앞 500개 이메일까지만 GitHub 계정으로 이어 준다(GitHub 문서). 그 뒤는 계정 없는 기여자라 찾을 수 없다
        const val MAX_CONTRIBUTOR_PAGES = 5

        // commitCount가 "그 자격으로는 보이지 않는 저장소"를 알리는 값(커밋 수는 음수가 아니다)
        const val NOT_VISIBLE = -1

        // 한도에 걸렸는지 가리는 종류: 기여자 목록(일반 한도)과 검색(검색 한도)
        const val CORE = "core"
        const val SEARCH = "search"

        // 검색 한도는 인증한 요청이 분당 30번이다(GitHub 문서). OAuth 앱 자격의 검색은 서버 전체에서 이 수를 넘겨 보내지 않는다.
        // 사용자 토큰은 요청 하나가 저장소 10개 × 2번까지만 쓰고 폐기하므로 따로 세지 않는다
        val SEARCH_WINDOW: Duration = Duration.ofMinutes(1)
        const val APP_SEARCHES_PER_WINDOW = 30

        // 요청 하나가 GitHub를 부르는 시간. 지나면 남은 칸은 null이다(하고 있던 호출은 끝나기를 기다린다)
        val DEADLINE: Duration = Duration.ofSeconds(20)
    }
}
