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
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder
import org.springframework.boot.http.client.HttpClientSettings
import org.springframework.boot.http.client.HttpRedirects
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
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
// 인증: 그 사용자가 가져오기에서 쥐여 둔 GitHub App 사용자 토큰(GitHubUserTokens)이 있으면 공개 저장소까지 그 토큰으로 먼저 부르고
// (그 사용자 자신의 한도를 쓴다), 그 토큰으로 얻을 수 없는 저장소만 공개 목록과 같은 OAuth 앱 자격(Basic)으로 다시 부른다.
// 쥔 토큰이 없으면 앱 자격으로만 부른다. 토큰은 쓰고도 폐기하지 않는다(쥐는 시간 동안 여러 번 쓴다).
// OAuth 앱 자격은 서버의 모든 사용자가 한도를 나눠 쓰므로 일반 호출과 검색에 서버 전체 예산을 둔다(넘으면 부르지 않고 null).
// 숫자를 얻지 못한 칸은 null로 두고 전체를 실패시키지 않는다. 토큰·저장소 이름·응답 본문은 로그에 남기지 않는다(상태 코드와 개수만)
@Component
class GitHubContributionClient(
    private val gitHubProperties: GitHubProperties,
    private val gitHubAppProperties: GitHubAppProperties,
    private val gitHubUserTokens: GitHubUserTokens,
    restClientBuilder: RestClient.Builder,
    clientHttpRequestFactoryBuilder: ClientHttpRequestFactoryBuilder<*>,
    httpClientSettings: HttpClientSettings,
) : GitHubContributionCounter {

    private val log = LoggerFactory.getLogger(javaClass)

    // 리디렉션을 따라가지 않는다(이 클라이언트만. 시간 제한 등 나머지는 spring.http.clients 그대로다).
    // GitHub는 넘겼거나 이름을 바꾼 저장소의 옛 주소를 301로 새 주소에 잇는다. 따라가면 옛 이름으로 지금 남의 저장소를 세게 되고
    // 소유 여부(이름 비교)도 틀린다
    private val http = restClientBuilder
        .requestFactory(
            clientHttpRequestFactoryBuilder.build(httpClientSettings.withRedirects(HttpRedirects.DONT_FOLLOW)),
        )
        .defaultHeader(HttpHeaders.USER_AGENT, GitHubApi.USER_AGENT)
        .build()

    private val appCredential = Credential(gitHubProperties.apiBaseUrl, fallsBack = false) {
        it.setBasicAuth(gitHubProperties.clientId.orEmpty(), gitHubProperties.clientSecret.orEmpty())
    }

    // OAuth 앱 자격으로 보내는 호출의 서버 전체 예산. 한도는 자격마다라 이 서버의 모든 사용자가 나눠 쓴다
    private val appCoreBudget = Budget(APP_CORE_WINDOW, APP_CORE_PER_WINDOW)
    private val appSearchBudget = Budget(APP_SEARCH_WINDOW, APP_SEARCHES_PER_WINDOW)

    override fun count(userId: UserId, gitHubAccountId: String, fullNames: List<String>): List<GitHubContribution> {
        if (!gitHubProperties.isConfigured()) {
            throw ServiceUnavailableException(
                "GitHub 연결을 지금 쓸 수 없습니다",
                "dearby.github client-id·client-secret·redirect-uris(GITHUB_*) missing",
                ServiceUnavailableException.PROVIDER_DISABLED,
            )
        }
        val counting = Counting(userId, gitHubAccountId, login(gitHubAccountId))
        return fullNames.map(counting::count).also { gitHubContributions ->
            log.info(
                "GitHub contributions: {} repositories ({} by user token, {} by app, {} fallbacks to app), " +
                    "{} import required, {} values missing",
                gitHubContributions.size,
                counting.countedByUserToken,
                counting.countedByApp,
                counting.fallbacks,
                gitHubContributions.count { it.importRequired },
                gitHubContributions.sumOf {
                    listOf(it.commitCount, it.issueCount, it.pullRequestCount).count { n -> n == null }
                },
            )
        }
    }

    // 저장한 사용자 이름은 GitHub에서 바꿀 수 있어 바뀌지 않는 id로 지금 이름을 찾는다(공개 목록과 같다). 검색의 author:에 쓴다.
    // 이것만 전체 실패다: 이름이 없으면 이슈·PR을 하나도 셀 수 없다. 서버 전체 예산이 다 찼으면 GitHub 한도와 같이 429다
    private fun login(gitHubAccountId: String): String {
        val response =
            if (appCoreBudget.acquire()) get(appCredential, "/user/{id}", gitHubAccountId) else Response.Limited
        return when (response) {
            is Response.Ok -> response.body?.path("login")?.takeIf { it.isString }?.stringValue()
                ?.takeIf { it.isNotBlank() }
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

            Response.Forbidden, Response.Rejected, Response.Failed -> throw unavailable("GitHub /user/{id} failed")
        }
    }

    // 요청 하나의 세기. 쥔 토큰이 있으면(같은 계정, 기한 안) 공개 저장소까지 그 토큰으로 먼저 센다: 서버가 나눠 쓰는 앱 자격의 한도 대신
    // 그 사용자 자신의 GitHub 한도를 쓰려는 것이다. 그 토큰으로 숫자를 얻을 수 없으면(보이지 않음 404·422, 인증 거절 401·403, 한도)
    // 그 저장소(그 칸)만 OAuth 앱 자격으로 다시 부른다. 쥔 토큰이 없으면 앱 자격으로만 센다.
    // 토큰은 요청을 시작할 때 한 번만 찾고(기한도 그때 한 번만 본다) 이 요청이 끝날 때까지 쓴다.
    // 한도나 403으로 막힌 (자격, 종류)는 이 요청에서 더 부르지 않는다. DEADLINE(사용자 이름을 찾은 뒤부터 잰다)이 지나면 남은 칸은 null이다
    private inner class Counting(userId: UserId, private val gitHubAccountId: String, private val login: String) {
        private val app = Access(appCredential, appCoreBudget, appSearchBudget)

        // 사용자 토큰은 그 사용자의 한도라 서버 예산이 없다
        private val user: Access? = gitHubUserTokens.find(userId, gitHubAccountId)
            ?.let { token ->
                Access(Credential(gitHubAppProperties.apiBaseUrl, fallsBack = true) { it.setBearerAuth(token) })
            }
        private val deadline = Instant.now() + DEADLINE

        // 로그용: 커밋 수를 어느 자격으로 읽었는지(저장소 수)와, 사용자 토큰으로 얻지 못해 앱 자격으로 다시 부른 횟수
        var countedByUserToken = 0
            private set
        var countedByApp = 0
            private set
        var fallbacks = 0
            private set

        // 쥔 토큰으로 먼저, 그 토큰으로 셀 수 없으면 앱 자격으로. 어느 자격으로도 보이지 않으면 가져오기가 필요하다.
        // 다만 사용자 토큰이 한도나 403으로 막혀서 넘어온 것이면 앱 자격의 404는 "비공개라 앱 자격에 안 보인다"일 수 있어
        // 가져오기가 필요하다고 하지 않는다: 커밋 수는 모르는 것으로 두고 검색은 사용자 토큰으로 그대로 해 본다
        fun count(fullName: String): GitHubContribution {
            val byUser = user?.let { commits(it, fullName) }
            val byApp = if (user == null || byUser is Commits.Unavailable) commits(app, fullName) else null
            val userBlocked = (byUser as? Commits.Unavailable)?.blocked == true
            val unseen = byApp is Commits.Unavailable
            val access = user?.takeIf { byApp == null || unseen } ?: app
            if (unseen &&
                !userBlocked
            ) {
                return GitHubContribution(fullName, null, null, null, false, importRequired = true)
            }
            if (access === app) countedByApp++ else countedByUserToken++
            return GitHubContribution(
                fullName = fullName,
                commitCount = ((byApp ?: byUser) as? Commits.Counted)?.count,
                issueCount = searchCount(access, fullName, "is:issue"),
                pullRequestCount = searchCount(access, fullName, "is:pull-request"),
                // 저장소가 보였고(어느 자격으로든) 소유자 부분이 연결한 계정의 지금 이름이면 그 계정의 저장소다(조직 저장소는 아니다)
                owned = !unseen && fullName.substringBefore('/').equals(login, ignoreCase = true),
                importRequired = false,
            )
        }

        // 그 자격으로 읽은 그 저장소의 커밋 수. MAX_CONTRIBUTOR_PAGES쪽 안에 끝나지 않으면 수를 모른다
        private fun commits(access: Access, fullName: String): Commits {
            val (owner, repository) = fullName.split('/', limit = 2)
            return (1..MAX_CONTRIBUTOR_PAGES).firstNotNullOfOrNull { contributorsPage(access, owner, repository, it) }
                ?: Commits.Unknown
        }

        // 기여자 목록 한 쪽. 목록은 커밋 수가 많은 순서다. 그 계정이 나오면 그 수, 끝까지 없으면 0, 빈 저장소(204)도 0.
        // 첫 쪽이 404거나 사용자 토큰으로 얻을 수 없는 응답이면 그 자격으로는 셀 수 없다(한도·403으로 막힌 것인지 함께 알린다).
        // 그 밖의 실패는 수를 모른다. 그 계정이 없는 꽉 찬 쪽이면 다음 쪽을 봐야 한다(null)
        private fun contributorsPage(access: Access, owner: String, repository: String, page: Int): Commits? {
            val response = call(access.coreStopped, access.coreBudget) {
                get(access.credential, CONTRIBUTORS_PATH, owner, repository, page)
            }
            access.coreStopped = access.coreStopped || response.stops()
            val contributors = (response as? Response.Ok)?.body?.takeIf { it.isArray }
            val mine = contributors?.firstOrNull { it.path("id").asString("") == gitHubAccountId }
            return when {
                fallsBack(access, response) -> Commits.Unavailable(blocked = response.stops()).also { fallbacks++ }

                response == Response.NotFound && page == 1 -> Commits.Unavailable(blocked = false)

                response !is Response.Ok -> Commits.Unknown

                mine != null -> mine.path("contributions").takeIf(JsonNode::isIntegralNumber)?.asInt()
                    ?.let(Commits::Counted) ?: Commits.Unknown

                contributors == null || contributors.size() < PAGE_SIZE -> Commits.Counted(0)

                else -> null
            }
        }

        // 그 계정이 그 저장소에 작성한 이슈(또는 PR)의 수. 결과는 하나만 받고 total_count만 읽는다.
        // 볼 수 없는 저장소면 GitHub가 422를 준다. 검색이 시간 안에 끝나지 못해 incomplete_results가 true면
        // total_count가 실제보다 작을 수 있어 얻지 못한 것으로 둔다(작은 숫자가 맞는 숫자를 덮지 않게)
        private fun searchCount(access: Access, fullName: String, kind: String): Int? {
            val first = search(access, fullName, kind)
            val response = if (fallsBack(access, first)) search(app, fullName, kind).also { fallbacks++ } else first
            return (response as? Response.Ok)?.body
                ?.takeUnless { it.path("incomplete_results").asBoolean(false) }
                ?.path("total_count")?.takeIf(JsonNode::isIntegralNumber)?.asInt()
        }

        private fun search(access: Access, fullName: String, kind: String): Response {
            val response = call(access.searchStopped, access.searchBudget) {
                get(access.credential, "/search/issues?q={query}&per_page=1", "repo:$fullName author:$login $kind")
            }
            access.searchStopped = access.searchStopped || response.stops()
            return response
        }

        // 기한이 지났으면 부르지 않는다(실패로 본다). 이 요청에서 막힌 종류거나 서버 예산이 다 찼으면 GitHub를 부르지 않고
        // 한도에 걸린 것으로 본다
        private fun call(stopped: Boolean, budget: Budget?, request: () -> Response): Response = when {
            Instant.now() >= deadline -> Response.Failed
            stopped || (budget != null && !budget.acquire()) -> Response.Limited
            else -> request()
        }

        // 한도(또는 다 찬 서버 예산)와 403은 같은 종류를 이 요청에서 더 부르지 않게 한다.
        // 403은 한도 헤더가 없어도 그렇다: 권한이 모자라거나 GitHub가 막은 것이라 다시 불러도 같다
        private fun Response.stops() = this == Response.Limited || this == Response.Forbidden

        // 사용자 토큰으로 얻을 수 없는 응답이면 앱 자격으로 다시 부른다(앱 자격 다음은 없다)
        private fun fallsBack(access: Access, response: Response) = access.credential.fallsBack && response in ELSEWHERE
    }

    // 한도에 걸린 응답(GitHubApi.rateLimited)은 Limited, 그 밖의 403은 Forbidden, 404와 3xx는 NotFound, 401·422는 Rejected.
    // 204(빈 저장소)는 본문 없는 Ok다. 나머지 실패(5xx·네트워크)는 Failed.
    // 한도·403·401·422는 warn으로 남기되 되돌아가기로 이어지는 것(사용자 토큰)은 debug다
    private fun get(credential: Credential, path: String, vararg variables: Any): Response = try {
        val entity = http.get().uri(credential.apiBaseUrl + path, *variables)
            .headers(credential.authorize)
            .header(GitHubApi.VERSION_HEADER, GitHubApi.VERSION)
            .accept(GitHubApi.JSON)
            .retrieve().toEntity(JsonNode::class.java)
        // 3xx(넘겼거나 이름을 바꾼 저장소의 옛 주소)는 그 이름의 저장소가 없는 것으로 본다
        if (entity.statusCode.is3xxRedirection) Response.NotFound else Response.Ok(entity.body)
    } catch (e: RestClientResponseException) {
        val status = e.statusCode.value()
        val limited = GitHubApi.rateLimited(e)
        val response = when {
            limited -> Response.Limited
            status == HttpStatus.FORBIDDEN.value() -> Response.Forbidden
            status == HttpStatus.NOT_FOUND.value() -> Response.NotFound
            status in REJECTED_STATUSES -> Response.Rejected
            else -> Response.Failed
        }
        // 사용자 토큰을 먼저 쓰면 보이지 않는 저장소의 404·422·403이 정상 흐름이다: 앱 자격으로 되돌아가는 응답은 debug로만 남기고
        // 요청마다의 요약 한 줄(count)에 되돌아간 횟수를 싣는다. 404는 어느 자격이든 정상이다
        if (response == Response.NotFound || (credential.fallsBack && response in ELSEWHERE)) {
            log.debug("GitHub contributions API: status {} rate limited {}", status, limited)
        } else {
            log.warn("GitHub contributions API failed: status {} rate limited {}", status, limited)
        }
        response
    } catch (e: RestClientException) {
        log.warn("GitHub contributions API failed: {}", e.javaClass.simpleName)
        Response.Failed
    }

    private fun unavailable(logMessage: String) =
        UpstreamFailedException("GitHub 기여 수를 지금 셀 수 없습니다. 잠시 뒤 다시 시도해 주세요", logMessage)

    // 어디에 어떤 인증으로 부르는지. fallsBack: 이 자격(사용자 토큰)으로 얻지 못하면 앱 자격으로 다시 부른다
    private class Credential(val apiBaseUrl: String, val fallsBack: Boolean, val authorize: (HttpHeaders) -> Unit)

    // 요청 하나가 자격 하나로 부르는 길: 서버 전체 예산(앱 자격만)과, 이 요청에서 그 종류(기여자 목록·검색)가 막혔는지
    private class Access(val credential: Credential, val coreBudget: Budget? = null, val searchBudget: Budget? = null) {
        var coreStopped = false
        var searchStopped = false
    }

    // 한 자격으로 읽은 저장소의 커밋 수: 수, 수를 모름(실패·쪽 상한), 이 자격으로는 셀 수 없음(다른 자격으로 넘어간다).
    // blocked: 보이지 않아서가 아니라 한도나 403으로 막혀서 셀 수 없었다
    private sealed interface Commits {
        class Counted(val count: Int) : Commits
        data object Unknown : Commits
        class Unavailable(val blocked: Boolean) : Commits
    }

    // 최근 window 동안 max번까지만 내주는 횟수 창(서버 메모리. 인스턴스가 여럿이면 인스턴스마다 따로 센다)
    private class Budget(private val window: Duration, private val max: Int) {
        private val calls = ArrayDeque<Instant>()

        @Synchronized
        fun acquire(): Boolean {
            val now = Instant.now()
            while (calls.isNotEmpty() && calls.first() + window <= now) calls.removeFirst()
            return (calls.size < max).also { if (it) calls.addLast(now) }
        }
    }

    private sealed interface Response {
        class Ok(val body: JsonNode?) : Response
        data object NotFound : Response
        data object Limited : Response
        data object Forbidden : Response
        data object Rejected : Response
        data object Failed : Response
    }

    private companion object {
        const val ACCOUNT_NOT_FOUND = "GITHUB_ACCOUNT_NOT_FOUND"

        // 인증이 거절됐거나(401) 볼 수 없는 저장소를 검색했다(422)
        val REJECTED_STATUSES = setOf(HttpStatus.UNAUTHORIZED.value(), HttpStatus.UNPROCESSABLE_CONTENT.value())

        // 사용자 토큰이 이렇게 답하면 그 저장소(그 칸)를 앱 자격으로 다시 부른다
        val ELSEWHERE = setOf(Response.NotFound, Response.Forbidden, Response.Rejected, Response.Limited)

        const val PAGE_SIZE = 100 // per_page의 최대값
        const val CONTRIBUTORS_PATH = "/repos/{owner}/{repo}/contributors?per_page=$PAGE_SIZE&page={page}"

        // 기여자 목록은 커밋이 많은 순서라 앞 300명 안에 없으면 수를 모르는 것으로 둔다(null).
        // 쪽을 더 넘기면 요청 하나가 앱 자격의 한도를 너무 많이 쓴다(GitHub가 계정으로 이어 주는 것은 앞 500개 이메일까지다)
        const val MAX_CONTRIBUTOR_PAGES = 3

        // OAuth 앱 자격의 일반 한도는 앱마다 시간당 5000번이고 공개 저장소 목록(GitHubOAuthClient)과 나눠 쓴다.
        // 세기 요청 하나는 앱 자격으로 사용자 조회 1번 + 저장소 10개 × 기여자 목록 3쪽 = 31번까지 부르고,
        // 한 사용자는 10분에 5번(SocialLinkService)이라 혼자서 시간당 930번까지 쓸 수 있다.
        // 세기 전체가 쓰는 몫을 시간당 1500번(한도의 30%)으로 막아 나머지를 목록에 남긴다. 넘으면 부르지 않고 그 칸이 null이다
        val APP_CORE_WINDOW: Duration = Duration.ofHours(1)
        const val APP_CORE_PER_WINDOW = 1500

        // 검색 한도는 인증한 요청이 분당 30번이다(GitHub 문서). OAuth 앱 자격의 검색은 서버 전체에서 이 수를 넘겨 보내지 않는다.
        // 요청 하나가 저장소 10개 × 2번 = 20번까지 부른다. 사용자 토큰의 검색은 그 사용자의 한도라 따로 세지 않는다
        // (넘으면 GitHub가 한도로 답하고 그 칸이 null이다)
        val APP_SEARCH_WINDOW: Duration = Duration.ofMinutes(1)
        const val APP_SEARCHES_PER_WINDOW = 30

        // 요청 하나가 저장소를 세는 시간(사용자 이름을 찾은 뒤부터). 지나면 남은 칸은 null이다(하고 있던 호출은 끝나기를 기다린다)
        val DEADLINE: Duration = Duration.ofSeconds(20)
    }
}
