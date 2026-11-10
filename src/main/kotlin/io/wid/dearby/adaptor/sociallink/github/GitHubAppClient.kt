package io.wid.dearby.adaptor.sociallink.github

import io.wid.dearby.application.profile.required.GitHubAuthorization
import io.wid.dearby.application.profile.required.GitHubRepositoryImport
import io.wid.dearby.application.profile.required.GitHubRepositoryImporter
import io.wid.dearby.application.profile.required.GitHubRepositorySummary
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UpstreamFailedException
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.time.Instant

// GitHub 저장소 가져오기(docs/api/profile.md "GitHub 저장소 목록·가져오기", 2026-11-10 사용자 요청 #77: 비공개·조직 저장소도 사용자가 고르면).
// OAuth 앱으로 비공개 저장소를 보려면 코드 읽기·쓰기까지 따라오는 repo scope뿐이라, 권한이 저장소 Metadata 읽기뿐인 GitHub App을 쓴다.
// 사용자가 앱을 설치하며 저장소를 고르고(조직은 소유자가 설치), 앱·웹이 PKCE로 받은 인가 code를 사용자 토큰으로 바꾼 뒤 →
// GET /user(연결한 계정인지) → GET /user/installations → 설치마다 GET /user/installations/{id}/repositories → 토큰 폐기.
// 사용자 토큰은 "사용자와 앱이 둘 다 접근할 수 있는 것"만 본다. 토큰은 저장하지 않는다.
// 토큰·인가 code·응답 본문·저장소 이름은 로그에 남기지 않는다(상태 코드와 GitHub 오류 이름, 개수만)
@Component
@EnableConfigurationProperties(GitHubAppProperties::class)
class GitHubAppClient(private val gitHubAppProperties: GitHubAppProperties, restClientBuilder: RestClient.Builder) :
    GitHubRepositoryImporter {

    private val log = LoggerFactory.getLogger(javaClass)
    private val http = restClientBuilder.defaultHeader(HttpHeaders.USER_AGENT, USER_AGENT).build()
    private val jsonMapper = JsonMapper.builder().build()

    // 꺼져 있으면 503, 허용하지 않은 redirectUri면 GitHub를 부르지 않고 400(형식 검사는 요청 DTO가 먼저 한다)
    override fun list(gitHubAccountId: String, gitHubAuthorization: GitHubAuthorization): GitHubRepositoryImport {
        if (!gitHubAppProperties.isConfigured()) {
            throw ServiceUnavailableException(
                "GitHub 저장소 가져오기를 지금 쓸 수 없습니다",
                "dearby.github-app client-id·client-secret·redirect-uris(GITHUB_APP_*) missing",
                ServiceUnavailableException.PROVIDER_DISABLED,
            )
        }
        if (gitHubAuthorization.redirectUri !in gitHubAppProperties.allowedRedirectUris) {
            throw InvalidInputException(
                "허용하지 않은 redirectUri입니다",
                "GitHub App redirectUri not in GITHUB_APP_REDIRECT_URIS",
            )
        }
        val accessToken = exchange(gitHubAuthorization)
        try {
            val accountId = get(accessToken, "/user").path("id").takeIf { it.isIntegralNumber }?.asString()
                ?: throw unavailable("GitHub /user without id")
            if (accountId != gitHubAccountId) {
                throw ConflictException(
                    "연결한 GitHub 계정과 다른 계정으로 인가했습니다. 연결한 계정으로 다시 시도해 주세요",
                    "GitHub App token account differs from connected account",
                    ACCOUNT_MISMATCH,
                )
            }
            return repositories(accessToken, gitHubAccountId)
        } finally {
            revoke(accessToken)
        }
    }

    // 한 요청이 오래 붙잡히지 않게 끊는다: 설치는 앞에서 MAX_INSTALLATIONS곳, 설치마다 MAX_PAGES쪽, 모두 합쳐 MAX_REPOSITORIES개,
    // 목록 읽기를 시작한 지 DEADLINE까지. 걸리면 그때까지 모은 것을 주고 잘렸다고 알린다(code가 1회용이라 실패로 돌리지 않는다).
    // 정지되거나 지워진 설치(저장소 호출이 403·404)는 건너뛰고 나머지를 준다
    private fun repositories(accessToken: String, gitHubAccountId: String): GitHubRepositoryImport {
        val deadline = Instant.now() + DEADLINE
        val repositories = LinkedHashMap<String, GitHubRepositorySummary>()
        val exhausted = { repositories.size >= MAX_REPOSITORIES || Instant.now() >= deadline }
        val installations = get(accessToken, "/user/installations?per_page=$PAGE_SIZE").path("installations")
            .mapNotNull { installation -> installation.path("id").takeIf { it.isIntegralNumber }?.asLong() }
        var truncated = installations.size > MAX_INSTALLATIONS
        for (id in installations.take(MAX_INSTALLATIONS)) {
            // 합계 상한이나 기한에 걸렸으면 남은 설치는 부르지 않는다
            if (exhausted()) {
                truncated = true
                break
            }
            val cut = readInstallation(accessToken, id, exhausted) { repository ->
                repository.toRepositorySummary(gitHubAccountId)?.let { repositories.putIfAbsent(it.fullName, it) }
            }
            truncated = truncated || cut
        }
        log.info(
            "GitHub App repositories: {} installations, {} repositories, truncated {}",
            installations.size,
            repositories.size,
            truncated,
        )
        return GitHubRepositoryImport(repositories.values.take(MAX_REPOSITORIES), truncated)
    }

    // 설치 하나의 저장소를 쪽마다 읽어 넘긴다. 끝까지 읽지 못하고 끊었으면 true. 정지되거나 지워진 설치는 읽은 데까지만 두고 false
    private fun readInstallation(
        accessToken: String,
        installationId: Long,
        exhausted: () -> Boolean,
        add: (JsonNode) -> Unit,
    ): Boolean {
        var page = 1
        var more = true
        while (more && page <= MAX_PAGES && !exhausted()) {
            val items = fetch(
                accessToken,
                SKIPPED_INSTALLATION_STATUSES,
                "/user/installations/{id}/repositories?per_page=$PAGE_SIZE&page={page}",
                installationId,
                page,
            )?.path("repositories")
            items?.forEach(add)
            more = items != null && items.size() == PAGE_SIZE
            page++
        }
        return more
    }

    // GitHub는 토큰 교환 실패를 대개 200과 본문의 error로 준다(GitHubOAuthClient와 같다). 인가 code 쪽 실패는 사용자가 다시 인가할 일(400),
    // 그 밖(incorrect_client_credentials = 설정 오류, 모르는 이름, error 없는 4xx·5xx, 네트워크)은 502
    private fun exchange(gitHubAuthorization: GitHubAuthorization): String {
        val form = LinkedMultiValueMap<String, String>().apply {
            add("client_id", gitHubAppProperties.clientId)
            add("client_secret", gitHubAppProperties.clientSecret)
            add("code", gitHubAuthorization.code)
            add("redirect_uri", gitHubAuthorization.redirectUri)
            add("code_verifier", gitHubAuthorization.codeVerifier)
        }
        val token = try {
            http.post().uri(gitHubAppProperties.tokenUri).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .accept(MediaType.APPLICATION_JSON)
                .body(form).retrieve().body(JsonNode::class.java)
                ?: throw unavailable("GitHub App token response empty")
        } catch (e: RestClientResponseException) {
            val error = runCatching { e.getResponseBodyAs(JsonNode::class.java)?.text("error") }.getOrNull()
            throw exchangeFailure(error, e.statusCode.value(), e)
        } catch (e: RestClientException) {
            log.warn("GitHub App token exchange failed: {}", e.javaClass.simpleName)
            throw unavailable("GitHub App token exchange failed: ${e.javaClass.simpleName}", e)
        }
        token.text("error")?.let { throw exchangeFailure(it, HttpStatus.OK.value()) }
        return token.text("access_token") ?: throw unavailable("GitHub App token response without access_token")
    }

    private fun exchangeFailure(error: String?, status: Int, cause: Throwable? = null): RuntimeException =
        if (error in CODE_ERRORS) {
            InvalidInputException(
                "GitHub 인가를 확인하지 못했습니다. 다시 시도해 주세요",
                "GitHub App token exchange rejected: $error ($status)",
                CODE_INVALID,
                cause,
            )
        } else {
            log.warn("GitHub App token exchange failed: status {} error {}", status, error)
            unavailable("GitHub App token exchange failed: $status ${error.orEmpty()}", cause)
        }

    private fun get(accessToken: String, path: String, vararg variables: Any): JsonNode =
        fetch(accessToken, emptySet(), path, *variables) ?: throw unavailable("GitHub App API response empty")

    // 한도에 걸리면 GitHub는 403이나 429를 주고 x-ratelimit-remaining이 0이거나 retry-after가 있다. 그 밖(방금 받은 토큰의 401 포함)은 502.
    // 한도가 아닌 실패의 상태가 skippedStatuses에 있으면 null을 준다(부르는 쪽이 건너뛴다)
    private fun fetch(accessToken: String, skippedStatuses: Set<Int>, path: String, vararg variables: Any): JsonNode? =
        try {
            http.get().uri(gitHubAppProperties.apiBaseUrl + path, *variables)
                .header(HttpHeaders.AUTHORIZATION, "Bearer $accessToken")
                .header(API_VERSION_HEADER, API_VERSION)
                .accept(GITHUB_JSON)
                .retrieve().body(JsonNode::class.java) ?: throw unavailable("GitHub App API response empty")
        } catch (e: RestClientResponseException) {
            val status = e.statusCode.value()
            val headers = e.responseHeaders
            val limited = status in RATE_LIMIT_STATUSES &&
                (headers?.getFirst(RATE_LIMIT_REMAINING) == "0" || headers?.getFirst(HttpHeaders.RETRY_AFTER) != null)
            log.warn("GitHub App API failed: status {} rate limited {}", status, limited)
            when {
                limited -> throw TooManyRequestsException(
                    "GitHub 요청이 많아 지금 불러올 수 없습니다. 잠시 뒤 다시 시도해 주세요",
                    "GitHub App API rate limited ($status)",
                    GitHubRepositoryImporter.RATE_LIMITED,
                )

                status in skippedStatuses -> null

                else -> throw unavailable("GitHub App API failed: $status", e)
            }
        } catch (e: RestClientException) {
            log.warn("GitHub App API failed: {}", e.javaClass.simpleName)
            throw unavailable("GitHub App API failed: ${e.javaClass.simpleName}", e)
        }

    // 쓴 토큰을 바로 폐기한다(DELETE /applications/{client_id}/token, 앱 자격의 Basic 인증). 승인(grant)은 지우지 않아 다음 인가는 바로 된다.
    // 폐기가 실패해도 목록은 준다(토큰은 8시간 뒤 만료된다)
    private fun revoke(accessToken: String) {
        try {
            http.method(HttpMethod.DELETE)
                .uri("${gitHubAppProperties.apiBaseUrl}/applications/{clientId}/token", gitHubAppProperties.clientId)
                .headers {
                    it.setBasicAuth(gitHubAppProperties.clientId.orEmpty(), gitHubAppProperties.clientSecret.orEmpty())
                }
                .header(API_VERSION_HEADER, API_VERSION)
                .accept(GITHUB_JSON)
                .contentType(MediaType.APPLICATION_JSON)
                // 문자열로 보내 Content-Length가 붙게 한다(객체로 보내면 본문이 조각 전송된다)
                .body(jsonMapper.writeValueAsString(mapOf("access_token" to accessToken)))
                .retrieve().toBodilessEntity()
        } catch (e: RestClientResponseException) {
            log.warn("GitHub App token revoke failed: status {}", e.statusCode.value())
        } catch (e: RestClientException) {
            log.warn("GitHub App token revoke failed: {}", e.javaClass.simpleName)
        }
    }

    private fun unavailable(logMessage: String, cause: Throwable? = null) =
        UpstreamFailedException("GitHub 저장소를 지금 불러올 수 없습니다. 잠시 뒤 다시 시도해 주세요", logMessage, cause)

    private fun JsonNode.text(field: String): String? =
        path(field).takeIf { it.isString }?.stringValue()?.takeIf { it.isNotBlank() }

    private companion object {
        const val USER_AGENT = "dearby-server"
        const val API_VERSION_HEADER = "X-GitHub-Api-Version"
        const val API_VERSION = "2026-03-10"
        val GITHUB_JSON = MediaType.parseMediaType("application/vnd.github+json")

        const val PAGE_SIZE = 100 // per_page의 최대값
        const val MAX_INSTALLATIONS = 20
        const val MAX_PAGES = 5
        const val MAX_REPOSITORIES = 1000
        val DEADLINE: Duration = Duration.ofSeconds(20)

        // 정지된 설치(403)와 지워진 설치(404)
        val SKIPPED_INSTALLATION_STATUSES = setOf(HttpStatus.FORBIDDEN.value(), HttpStatus.NOT_FOUND.value())

        val CODE_ERRORS = setOf("bad_verification_code", "redirect_uri_mismatch", "invalid_grant")
        const val RATE_LIMIT_REMAINING = "x-ratelimit-remaining"
        val RATE_LIMIT_STATUSES = setOf(HttpStatus.FORBIDDEN.value(), HttpStatus.TOO_MANY_REQUESTS.value())

        const val CODE_INVALID = "GITHUB_CODE_INVALID"
        const val ACCOUNT_MISMATCH = "GITHUB_ACCOUNT_MISMATCH"
    }
}
