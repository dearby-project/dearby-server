package io.wid.dearby.adaptor.applink

import io.wid.dearby.application.project.required.GooglePlayApp
import io.wid.dearby.application.project.required.GooglePlayAppLister
import io.wid.dearby.application.project.required.GooglePlayAuthorization
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.project.RelatedApp
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode

// Play Console 앱 목록(docs/api/project.md "Play Console에서 불러오기", 2026-11-10 사용자 결정 #39: OAuth 2.0 사용자 동의).
// 클라이언트가 범위 playdeveloperreporting으로 받은 인가 code를 client secret으로 토큰으로 바꾸고 →
// Play Developer Reporting API의 apps:search("Searches for Apps accessible by the user")를 끝 쪽까지 읽는다.
// code는 우리 클라이언트로만 바뀌므로 토큰이 우리 앱의 동의에서 나왔는지 따로 확인하지 않아도 된다.
// 구글 토큰(access·refresh)은 이 호출에만 쓰고 버린다. code·토큰·응답 본문은 로그에 남기지 않는다(상태 코드와 구글 오류 이름만)
@Component
@EnableConfigurationProperties(GooglePlayProperties::class)
class GooglePlayConsoleClient(
    private val googlePlayProperties: GooglePlayProperties,
    restClientBuilder: RestClient.Builder,
) : GooglePlayAppLister {

    private val log = LoggerFactory.getLogger(javaClass)
    private val http = restClientBuilder.build()

    // 꺼져 있으면 503, 허용하지 않은 redirectUri면 구글을 부르지 않고 400(형식 검사는 요청 DTO가 먼저 한다)
    override fun list(googlePlayAuthorization: GooglePlayAuthorization): List<GooglePlayApp> {
        if (!googlePlayProperties.isConfigured()) {
            throw ServiceUnavailableException(
                "Play Console 불러오기를 지금 쓸 수 없습니다",
                "dearby.google-play client-id·client-secret(GOOGLE_PLAY_*) missing",
                ServiceUnavailableException.PROVIDER_DISABLED,
            )
        }
        val redirectUri = googlePlayAuthorization.redirectUri
        if (redirectUri != null && redirectUri !in googlePlayProperties.allowedRedirectUris) {
            throw InvalidInputException(
                "허용하지 않은 redirectUri입니다",
                "Google Play redirectUri not in GOOGLE_PLAY_REDIRECT_URIS",
            )
        }
        val accessToken = exchange(googlePlayAuthorization.code, redirectUri)
        val apps = mutableListOf<GooglePlayApp>()
        var pageToken: String? = null
        var pages = 0
        do {
            val page = search(accessToken, pageToken)
            page.path("apps").forEach { app -> googlePlayApp(app)?.let(apps::add) }
            pageToken = page.text("nextPageToken")
            pages++
        } while (pageToken != null && pages < MAX_PAGES)
        if (pageToken != null) log.warn("Google Play apps:search has more than {} pages; rest dropped", MAX_PAGES)
        return apps
    }

    // 앱의 서버 인가 code는 redirect_uri를 빈 값으로 바꾼다(구글 iOS 서버 접근 안내의 예제). 웹 팝업 방식은 인가를 연 페이지의 origin이다.
    // 구글 토큰 엔드포인트의 오류 표(OpenID Connect 참조): invalid_grant 400은 code가 틀렸거나 만료·폐기됐거나 인가 요청의 redirect URI와
    // 맞지 않는 것이고, invalid_request 400은 값이 틀린 요청이다(우리는 칸을 모두 보내므로 클라이언트가 보낸 code·redirectUri 탓이다).
    // 둘은 사용자가 다시 인가할 일(400). redirect_uri_mismatch는 표에 인가 단계 오류로만 있지만 교환에서 400으로 와도 같은 뜻이라 함께 받는다.
    // 그 밖(401 invalid_client, 400 unauthorized_client·unsupported_grant_type·invalid_scope = 설정 오류, 5xx, 네트워크)은 502.
    // 응답의 scope에 Play Console 범위가 없으면 사용자가 그 권한을 끈 것이다
    private fun exchange(code: String, redirectUri: String?): String {
        val form = LinkedMultiValueMap<String, String>().apply {
            add("client_id", googlePlayProperties.clientId)
            add("client_secret", googlePlayProperties.clientSecret)
            add("grant_type", "authorization_code")
            add("code", code)
            add("redirect_uri", redirectUri.orEmpty())
        }
        val token = try {
            http.post().uri(googlePlayProperties.tokenUri).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .accept(MediaType.APPLICATION_JSON)
                .body(form).retrieve().body(JsonNode::class.java) ?: throw unavailable("Google token response empty")
        } catch (e: RestClientResponseException) {
            val error = runCatching { e.getResponseBodyAs(JsonNode::class.java)?.text("error") }.getOrNull()
            if (e.statusCode.value() == HttpStatus.BAD_REQUEST.value() && error in CODE_ERRORS) {
                throw InvalidInputException(
                    "구글 인가를 확인하지 못했습니다. 다시 시도해 주세요",
                    "Google token exchange rejected: $error (${e.statusCode.value()})",
                    CODE_INVALID,
                    e,
                )
            }
            log.warn("Google token exchange failed: status {} error {}", e.statusCode.value(), error)
            throw unavailable("Google token exchange failed: ${e.statusCode.value()} ${error.orEmpty()}", e)
        } catch (e: RestClientException) {
            log.warn("Google token exchange failed: {}", e.javaClass.simpleName)
            throw unavailable("Google token exchange failed: ${e.javaClass.simpleName}", e)
        }
        val scopes = token.text("scope")?.split(' ')
        if (scopes != null && SCOPE !in scopes) throw scopeMissing("Google token without Play scope")
        return token.text("access_token") ?: throw unavailable("Google token response without access_token")
    }

    // 한 쪽에 최대 크기(1000)로 받는다. 403은 구글 오류의 이름으로 가른다: 우리 구글 클라우드 프로젝트에서 API가 꺼져 있으면(SERVICE_DISABLED)
    // 설정 오류라 502, 범위가 모자라면(ACCESS_TOKEN_SCOPE_INSUFFICIENT) 400, 그 밖은 그 계정에 Play Console 권한이 없는 것(403). 429는 한도
    private fun search(accessToken: String, pageToken: String?): JsonNode = try {
        // pageToken은 템플릿 변수로 넣어 +·/·= 같은 글자까지 인코딩한다(그냥 붙이면 +가 그대로 나가 공백으로 읽힌다)
        val search = "${googlePlayProperties.apiBaseUrl}/v1beta1/apps:search?pageSize=$PAGE_SIZE"
        val request = if (pageToken == null) {
            http.get().uri(search)
        } else {
            http.get().uri("$search&pageToken={pageToken}", pageToken)
        }
        request
            .header(HttpHeaders.AUTHORIZATION, "Bearer $accessToken")
            .accept(MediaType.APPLICATION_JSON)
            .retrieve().body(JsonNode::class.java) ?: throw unavailable("Google Play apps:search empty")
    } catch (e: RestClientResponseException) {
        val error = runCatching { e.getResponseBodyAs(JsonNode::class.java)?.path("error") }.getOrNull()
        val reasons = error?.path("details")?.mapNotNull { it.text("reason") }.orEmpty()
        val status = e.statusCode.value()
        log.warn("Google Play apps:search failed: status {} {} {}", status, error?.text("status"), reasons)
        throw when {
            status == HttpStatus.TOO_MANY_REQUESTS.value() -> TooManyRequestsException(
                "구글 요청이 많아 지금 불러올 수 없습니다. 잠시 뒤 다시 시도해 주세요",
                "Google Play apps:search 429",
                GooglePlayAppLister.RATE_LIMITED,
            )

            status != HttpStatus.FORBIDDEN.value() || SERVICE_DISABLED in reasons ->
                unavailable("Google Play apps:search failed: $status $reasons", e)

            SCOPE_INSUFFICIENT in reasons -> scopeMissing("Google Play apps:search 403 $reasons")

            else -> ForbiddenException(
                "이 구글 계정으로는 Play Console 앱을 볼 수 없습니다",
                "Google Play apps:search 403 $reasons",
                ACCESS_DENIED,
            )
        }
    } catch (e: RestClientException) {
        log.warn("Google Play apps:search failed: {}", e.javaClass.simpleName)
        throw unavailable("Google Play apps:search failed: ${e.javaClass.simpleName}", e)
    }

    // 프로젝트에 저장할 수 없는 패키지 이름(스토어 주소 규칙에 맞지 않는 값)은 뺀다. 이름은 Play Console에 적힌 최신 제목이다
    private fun googlePlayApp(app: JsonNode): GooglePlayApp? {
        val packageName = app.text("packageName")?.takeIf(GooglePlayLinkResolver.PACKAGE_NAME::matches) ?: return null
        return GooglePlayApp(
            packageName,
            app.text("displayName")?.take(RelatedApp.MAX_NAME_LENGTH),
            GooglePlayLinkResolver.storeUrl(packageName),
        )
    }

    private fun scopeMissing(logMessage: String) =
        InvalidInputException("구글 동의 화면에서 Play Console 앱 보기 권한을 허용해 주세요", logMessage, SCOPE_MISSING)

    private fun unavailable(logMessage: String, cause: Throwable? = null) =
        UpstreamFailedException("Play Console 앱을 지금 불러올 수 없습니다. 잠시 뒤 다시 시도해 주세요", logMessage, cause)

    private fun JsonNode.text(field: String): String? =
        path(field).takeIf { it.isString }?.stringValue()?.trim()?.ifEmpty { null }

    private companion object {
        const val SCOPE = "https://www.googleapis.com/auth/playdeveloperreporting"
        const val PAGE_SIZE = 1000 // apps:search의 최대값
        const val MAX_PAGES = 5 // 한 계정의 앱이 5000개를 넘지는 않는다고 보고 끊는다

        val CODE_ERRORS = setOf("invalid_grant", "invalid_request", "redirect_uri_mismatch")
        const val SERVICE_DISABLED = "SERVICE_DISABLED"
        const val SCOPE_INSUFFICIENT = "ACCESS_TOKEN_SCOPE_INSUFFICIENT"

        const val CODE_INVALID = "GOOGLE_PLAY_CODE_INVALID"
        const val SCOPE_MISSING = "GOOGLE_PLAY_SCOPE_MISSING"
        const val ACCESS_DENIED = "GOOGLE_PLAY_ACCESS_DENIED"
    }
}
