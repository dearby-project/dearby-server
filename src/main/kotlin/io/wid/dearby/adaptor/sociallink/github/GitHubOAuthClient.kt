package io.wid.dearby.adaptor.sociallink.github

import io.wid.dearby.application.profile.required.GitHubAccount
import io.wid.dearby.application.profile.required.GitHubAccountVerifier
import io.wid.dearby.application.profile.required.GitHubAuthorization
import io.wid.dearby.application.profile.required.GitHubRepositoryImporter
import io.wid.dearby.application.profile.required.GitHubRepositoryLister
import io.wid.dearby.application.profile.required.GitHubRepositoryPage
import io.wid.dearby.application.profile.required.GitHubRepositorySummary
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UpstreamFailedException
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

// GitHub 연결(docs/api/profile.md "GitHub 연결", 2026-11-09 사용자 결정 #20). 디스코드 로그인과 같은 구조다:
// 앱·웹이 PKCE(S256)로 받은 인가 코드를 client secret과 code_verifier로 토큰으로 바꾸고 → GET /user로 사용자 id·login을 읽는다.
// scope 없이 받은 토큰도 공개 정보(/user의 login·id)는 읽는다. state는 클라이언트가 확인하고 서버 상태는 없다.
// GitHub 토큰은 저장하지 않고 버린다. 토큰·인가 코드·응답 본문은 로그에 남기지 않는다(상태 코드와 GitHub 오류 이름만).
// 저장소 목록("GitHub 저장소 목록·가져오기", #77)은 사용자 토큰이 없으므로 OAuth 앱의 client id·secret(Basic 인증)으로 공개 정보만 읽는다:
// GitHub 문서 "OAuth apps can also use their client ID and client secret to fetch public data"(한도는 앱마다 시간당 5000번)
@Component
@EnableConfigurationProperties(GitHubProperties::class)
class GitHubOAuthClient(private val gitHubProperties: GitHubProperties, restClientBuilder: RestClient.Builder) :
    GitHubAccountVerifier,
    GitHubRepositoryLister {

    private val log = LoggerFactory.getLogger(javaClass)
    private val http = restClientBuilder.defaultHeader(HttpHeaders.USER_AGENT, USER_AGENT).build()

    // 꺼져 있으면 503, 허용하지 않은 redirectUri면 GitHub를 부르지 않고 400(형식 검사는 요청 DTO가 먼저 한다)
    override fun verify(gitHubAuthorization: GitHubAuthorization): GitHubAccount {
        requireConfigured()
        if (gitHubAuthorization.redirectUri !in gitHubProperties.allowedRedirectUris) {
            throw InvalidInputException("허용하지 않은 redirectUri입니다", "GitHub redirectUri not in GITHUB_REDIRECT_URIS")
        }
        val user = currentUser(exchange(gitHubAuthorization))
        val id = user.path("id").takeIf { it.isIntegralNumber }?.asString()
        val login = user.text("login")
        if (id == null || login == null) throw unavailable("GitHub /user without id or login")
        return GitHubAccount(id, login)
    }

    // 저장한 사용자 이름(login)은 GitHub에서 바꿀 수 있고 옛 이름은 다른 사람이 가져갈 수 있어, 바뀌지 않는 id로 지금 이름을 먼저 찾는다
    // (GET /user/{account_id}). 그 이름으로 공개 저장소를 읽는다(GET /users/{username}/repos, type=all. 소유한 것 말고 무엇이
    // 더 오는지(협력자·조직 저장소)는 GitHub 문서에 없어 확인하지 못했다).
    // 다음 쪽이 있는지는 Link 헤더의 rel="next"로 안다. 비공개 저장소는 앱 자격으로는 오지 않지만 와도 뺀다
    override fun list(gitHubAccountId: String, page: Int): GitHubRepositoryPage {
        requireConfigured()
        val login = publicGet("/user/{id}", gitHubAccountId).body?.text("login")
            ?: throw unavailable("GitHub /user/{id} without login")
        val response =
            publicGet("/users/{login}/repos?type=all&sort=pushed&per_page=$PAGE_SIZE&page={page}", login, page)
        val repositories =
            response.body?.takeIf { it.isArray } ?: throw unavailable("GitHub repos response not an array")
        val items = repositories.mapNotNull { it.toRepositorySummary(gitHubAccountId) }.filterNot { it.private }
        val hasNext = response.headers[HttpHeaders.LINK].orEmpty().any { NEXT_LINK in it }
        return GitHubRepositoryPage(items, if (hasNext) page + 1 else null)
    }

    // 한도에 걸리면 GitHub는 403이나 429를 주고 x-ratelimit-remaining이 0이거나(1차 한도) retry-after가 있다(2차 한도).
    // 404는 그 계정이 없어진 것, 그 밖(401 = client secret이 틀린 설정 오류, 5xx, 네트워크)은 502
    private fun publicGet(path: String, vararg variables: Any): ResponseEntity<JsonNode> = try {
        http.get().uri(gitHubProperties.apiBaseUrl + path, *variables)
            .headers { it.setBasicAuth(gitHubProperties.clientId.orEmpty(), gitHubProperties.clientSecret.orEmpty()) }
            .header(API_VERSION_HEADER, API_VERSION)
            .accept(GITHUB_JSON)
            .retrieve().toEntity(JsonNode::class.java)
    } catch (e: RestClientResponseException) {
        val status = e.statusCode.value()
        val headers = e.responseHeaders
        val limited = status in RATE_LIMIT_STATUSES &&
            (headers?.getFirst(RATE_LIMIT_REMAINING) == "0" || headers?.getFirst(HttpHeaders.RETRY_AFTER) != null)
        log.warn("GitHub public API failed: status {} rate limited {}", status, limited)
        throw when {
            limited -> TooManyRequestsException(
                "GitHub 요청이 많아 지금 불러올 수 없습니다. 잠시 뒤 다시 시도해 주세요",
                "GitHub public API rate limited ($status)",
                GitHubRepositoryImporter.RATE_LIMITED,
            )

            status == HttpStatus.NOT_FOUND.value() -> NotFoundException(
                "연결한 GitHub 계정을 찾을 수 없습니다. 다시 연결해 주세요",
                "GitHub public API 404",
                ACCOUNT_NOT_FOUND,
            )

            else -> unavailable("GitHub public API failed: $status", e)
        }
    } catch (e: RestClientException) {
        log.warn("GitHub public API failed: {}", e.javaClass.simpleName)
        throw unavailable("GitHub public API failed: ${e.javaClass.simpleName}", e)
    }

    private fun requireConfigured() {
        if (!gitHubProperties.isConfigured()) {
            throw ServiceUnavailableException(
                "GitHub 연결을 지금 쓸 수 없습니다",
                "dearby.github client-id·client-secret·redirect-uris(GITHUB_*) missing",
                ServiceUnavailableException.PROVIDER_DISABLED,
            )
        }
    }

    // Accept: application/json이어야 JSON으로 준다(기본은 form 인코딩). 새로 만든 OAuth 앱은 refresh token도 함께 주지만 쓰지 않고 버린다
    private fun exchange(gitHubAuthorization: GitHubAuthorization): String {
        val form = LinkedMultiValueMap<String, String>().apply {
            add("client_id", gitHubProperties.clientId)
            add("client_secret", gitHubProperties.clientSecret)
            add("code", gitHubAuthorization.code)
            add("redirect_uri", gitHubAuthorization.redirectUri)
            add("code_verifier", gitHubAuthorization.codeVerifier)
        }
        val token = try {
            http.post().uri(gitHubProperties.tokenUri).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .accept(MediaType.APPLICATION_JSON)
                .body(form).retrieve().body(JsonNode::class.java) ?: throw unavailable("GitHub token response empty")
        } catch (e: RestClientResponseException) {
            val error = runCatching { e.getResponseBodyAs(JsonNode::class.java)?.text("error") }.getOrNull()
            throw exchangeFailure(error, e.statusCode.value(), e)
        } catch (e: RestClientException) {
            log.warn("GitHub token exchange failed: {}", e.javaClass.simpleName)
            throw unavailable("GitHub token exchange failed: ${e.javaClass.simpleName}", e)
        }
        token.text("error")?.let { throw exchangeFailure(it, HttpStatus.OK.value()) }
        return token.text("access_token") ?: throw unavailable("GitHub token response without access_token")
    }

    // GitHub는 토큰 교환 실패를 대개 200과 본문의 error로 주고, PKCE verifier가 맞지 않으면 400 invalid_grant로 준다는 보고도 있다.
    // 그래서 상태가 아니라 error 이름으로 가른다: 인가 code 쪽(CODE_ERRORS)은 연결 실패(401), 기본 이메일 미인증은 사용자가 고칠 일(400),
    // 그 밖(incorrect_client_credentials = 설정 오류, 모르는 이름, error 없는 4xx·5xx)은 502
    private fun exchangeFailure(error: String?, status: Int, cause: Throwable? = null): RuntimeException =
        when (error) {
            in CODE_ERRORS -> AuthenticationFailedException(
                FAILED,
                "GitHub token exchange rejected: $error ($status)",
                cause,
            )

            UNVERIFIED_EMAIL -> InvalidInputException(
                "GitHub 계정의 기본 이메일을 인증한 뒤 다시 연결해 주세요",
                "GitHub token exchange rejected: $error",
                cause = cause,
            )

            else -> {
                log.warn("GitHub token exchange failed: status {} error {}", status, error)
                unavailable("GitHub token exchange failed: $status ${error.orEmpty()}", cause)
            }
        }

    // 401이면 방금 받은 토큰이 무효(연결 실패), 그 밖은 502
    private fun currentUser(accessToken: String): JsonNode = try {
        http.get().uri("${gitHubProperties.apiBaseUrl}/user")
            .header(HttpHeaders.AUTHORIZATION, "Bearer $accessToken")
            .header(API_VERSION_HEADER, API_VERSION)
            .accept(GITHUB_JSON)
            .retrieve().body(JsonNode::class.java) ?: throw unavailable("GitHub /user empty")
    } catch (e: RestClientResponseException) {
        if (e.statusCode.value() == HttpStatus.UNAUTHORIZED.value()) {
            throw AuthenticationFailedException(FAILED, "GitHub /user 401", cause = e)
        }
        log.warn("GitHub /user failed: status {}", e.statusCode.value())
        throw unavailable("GitHub /user failed: ${e.statusCode.value()}", e)
    } catch (e: RestClientException) {
        log.warn("GitHub /user failed: {}", e.javaClass.simpleName)
        throw unavailable("GitHub /user failed: ${e.javaClass.simpleName}", e)
    }

    private fun unavailable(logMessage: String, cause: Throwable? = null) =
        UpstreamFailedException("GitHub 연결을 지금 확인할 수 없습니다. 잠시 뒤 다시 시도해 주세요", logMessage, cause)

    private fun JsonNode.text(field: String): String? =
        path(field).takeIf { it.isString }?.stringValue()?.takeIf { it.isNotBlank() }

    private companion object {
        const val FAILED = "GitHub 연결을 확인하지 못했습니다"

        // GitHub API는 User-Agent가 없는 요청을 받지 않는다. 앱 이름을 쓴다
        const val USER_AGENT = "dearby-server"

        // REST API 버전. 빼면 2022-11-28(2028-03-10 지원 종료)로 처리되어 지금 버전을 적는다. /user의 login·id는 두 버전이 같다
        const val API_VERSION_HEADER = "X-GitHub-Api-Version"
        const val API_VERSION = "2026-03-10"
        val GITHUB_JSON = MediaType.parseMediaType("application/vnd.github+json")

        // 인가 code 쪽 실패: code가 틀렸거나 만료됐고(bad_verification_code, 다시 쓴 code도 이렇게 온다고 보지만 확인하지 못했다),
        // redirect_uri가 인가 요청과 다르고, code_verifier가 빠졌거나 맞지 않는다(invalid_grant)
        val CODE_ERRORS = setOf("bad_verification_code", "redirect_uri_mismatch", "invalid_grant")

        // 사용자의 GitHub 기본 이메일이 인증되지 않아 토큰을 주지 않는다
        const val UNVERIFIED_EMAIL = "unverified_user_email"

        const val PAGE_SIZE = 100 // per_page의 최대값
        const val NEXT_LINK = "rel=\"next\""
        const val RATE_LIMIT_REMAINING = "x-ratelimit-remaining"
        val RATE_LIMIT_STATUSES = setOf(HttpStatus.FORBIDDEN.value(), HttpStatus.TOO_MANY_REQUESTS.value())
        const val ACCOUNT_NOT_FOUND = "GITHUB_ACCOUNT_NOT_FOUND"
    }
}

// GitHub 저장소 응답에서 프로젝트 폼에 필요한 칸만 읽는다(이름이 없으면 null). 공개 목록(GitHubOAuthClient)과 GitHub App 목록(GitHubAppClient)이 함께 쓴다
internal fun JsonNode.toRepositorySummary(gitHubAccountId: String): GitHubRepositorySummary? {
    val fullName = path("full_name").takeIf { it.isString }?.stringValue()?.takeIf { it.isNotBlank() } ?: return null
    return GitHubRepositorySummary(
        fullName = fullName,
        private = path("private").asBoolean(false),
        owned = path("owner").path("id").asString("") == gitHubAccountId,
        fork = path("fork").asBoolean(false),
        createdAt = time("created_at"),
        pushedAt = time("pushed_at"),
    )
}

private fun JsonNode.time(field: String): OffsetDateTime? =
    path(field).takeIf { it.isString }?.stringValue()?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
