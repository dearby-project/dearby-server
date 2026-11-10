package io.wid.dearby.adaptor.applink

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import io.wid.dearby.application.project.required.AppStoreConnectApp
import io.wid.dearby.application.project.required.AppStoreConnectAppLister
import io.wid.dearby.application.project.required.AppStoreConnectApps
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UnprocessableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.project.RelatedApp
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode
import java.net.URI
import java.text.ParseException
import java.time.Duration
import java.time.Instant

// App Store Connect 앱 목록(docs/api/project.md "App Store Connect에서 불러오기", #80).
// 사용자의 브라우저·기기가 .p8 키로 서명한 ES256 JWT를 받아 Apple의 GET /v1/apps를 한 번 부른다. 키는 서버에 오지 않는다.
// 서명은 확인하지 못한다(공개 키가 없다). 대신 Apple에 보내기 전에 머리와 본문을 풀어, 수명이 짧고 앱 목록 조회로 좁힌 JWT만 넘긴다:
// 서버가 받은 JWT로 할 수 있는 일이 이 조회뿐이게 하려는 것이다. 서명이 맞는지는 Apple이 본다(401).
// JWT는 이 호출에만 쓰고 버린다. JWT·그 안의 값·응답 본문은 로그와 예외 메시지에 남기지 않는다(상태 코드와 Apple 오류 이름만)
@Component
@EnableConfigurationProperties(AppStoreConnectProperties::class)
class AppStoreConnectClient(
    private val appStoreConnectProperties: AppStoreConnectProperties,
    restClientBuilder: RestClient.Builder,
) : AppStoreConnectAppLister {

    private val log = LoggerFactory.getLogger(javaClass)
    private val http = restClientBuilder.build()

    // 다음 쪽은 따라가지 않는다(JWT의 scope가 이 요청 줄 하나만 허용한다). links.next가 있으면 truncated
    override fun list(token: String): AppStoreConnectApps {
        check(token)
        val page = fetch(token)
        return AppStoreConnectApps(
            items = page.path("data").mapNotNull(::appStoreConnectApp),
            truncated = page.path("links").text("next") != null,
        )
    }

    // Apple "Generating Tokens for API Requests": 머리 alg ES256·kid, 본문 aud appstoreconnect-v1·exp, 팀 키는 iss(발급자 id),
    // 개별 키는 iss 없이 sub "user", scope는 "GET /v1/apps?…" 같은 요청 줄 목록(있으면 그 요청만 허용된다).
    // 파서 예외는 메시지에 보낸 값이 들어 있을 수 있어 붙이지 않는다
    private fun check(token: String) {
        val jwt = try {
            SignedJWT.parse(token)
        } catch (_: ParseException) {
            throw invalid("JWT로 읽을 수 없습니다", "not a signed JWT")
        }
        val claims = try {
            jwt.jwtClaimsSet
        } catch (_: ParseException) {
            throw invalid("JWT로 읽을 수 없습니다", "claims unreadable")
        }
        if (jwt.header.algorithm != JWSAlgorithm.ES256) throw invalid("alg가 ES256이 아닙니다", "alg not ES256")
        if (jwt.header.keyID.isNullOrBlank()) throw invalid("kid가 없습니다", "kid missing")
        if (claims.audience != listOf(AUDIENCE)) throw invalid("aud가 $AUDIENCE 이 아닙니다", "aud mismatch")
        checkKeyKind(claims)
        checkExpiry(claims)
        checkScope(claims)
    }

    // 개별 키(sub "user", iss 없음)와 팀 키(iss 있음, sub 없음) 중 하나여야 한다
    private fun checkKeyKind(claims: JWTClaimsSet) {
        val individual = claims.subject == INDIVIDUAL_SUBJECT
        val team = !claims.issuer.isNullOrBlank()
        if (individual == team || (claims.subject != null && !individual)) {
            throw invalid("개별 키(sub \"user\")나 팀 키(iss) 중 하나의 모양이어야 합니다", "neither individual nor team key")
        }
    }

    // 이미 지났거나 5분보다 먼 exp는 받지 않는다(Apple은 20분까지 받지만 서버가 오래 쓸 수 있는 JWT를 받지 않으려는 것)
    private fun checkExpiry(claims: JWTClaimsSet) {
        val expiresAt = claims.expirationTime?.toInstant() ?: throw invalid("exp가 없습니다", "exp missing")
        val now = Instant.now()
        if (!expiresAt.isAfter(now)) throw invalid("이미 만료됐습니다", "expired")
        if (expiresAt.isAfter(now + MAX_LIFETIME)) {
            throw invalid("exp는 지금부터 ${MAX_LIFETIME.toMinutes()}분 안이어야 합니다", "exp too far")
        }
    }

    // scope가 없으면 그 키로 할 수 있는 모든 요청이 허용되는 JWT라 받지 않는다. 모든 항목이 앱 목록 조회여야 한다
    private fun checkScope(claims: JWTClaimsSet) {
        val scope = try {
            claims.getStringListClaim("scope")
        } catch (_: ParseException) {
            null
        }
        if (scope.isNullOrEmpty() || scope.any { !it.startsWith(SCOPE_PREFIX) }) {
            throw invalid("scope가 앱 목록 조회($APPS_REQUEST)로 좁혀져 있지 않습니다", "scope missing or too wide")
        }
    }

    // 요청 줄은 JWT의 scope와 글자 그대로 같아야 하므로 대괄호를 인코딩하지 않고 URI로 넘긴다(문자열 템플릿으로 넘기면 %5B·%5D가 된다).
    // 401·403은 Apple이 그 JWT를 받지 않은 것(서명이 틀림, 키가 폐기됨, 키에 앱을 볼 권한이 없음, scope가 요청과 다름)이라 422,
    // 429는 한도, 그 밖(5xx, 네트워크, 시간 초과)은 502
    private fun fetch(token: String): JsonNode = try {
        http.get().uri(URI.create(appStoreConnectProperties.apiBaseUrl + APPS_PATH))
            .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
            .accept(MediaType.APPLICATION_JSON)
            .retrieve().body(JsonNode::class.java) ?: throw unavailable("App Store Connect apps response empty")
    } catch (e: RestClientResponseException) {
        val error = runCatching {
            e.getResponseBodyAs(JsonNode::class.java)?.path("errors")?.firstOrNull()?.text("code")
        }.getOrNull()
        val status = e.statusCode.value()
        log.warn("App Store Connect apps failed: status {} {}", status, error)
        throw when (status) {
            HttpStatus.UNAUTHORIZED.value(), HttpStatus.FORBIDDEN.value() -> UnprocessableException(
                "Apple이 이 키를 받지 않았습니다. 키 ID·발급자 ID·키 파일과 키의 권한을 확인해 주세요",
                "App Store Connect apps rejected: $status ${error.orEmpty()}",
                TOKEN_REJECTED,
            )

            HttpStatus.TOO_MANY_REQUESTS.value() -> TooManyRequestsException(
                "Apple 요청이 많아 지금 불러올 수 없습니다. 잠시 뒤 다시 시도해 주세요",
                "App Store Connect apps 429",
                AppStoreConnectAppLister.RATE_LIMITED,
            )

            else -> unavailable("App Store Connect apps failed: $status ${error.orEmpty()}", e)
        }
    } catch (e: RestClientException) {
        log.warn("App Store Connect apps failed: {}", e.javaClass.simpleName)
        throw unavailable("App Store Connect apps failed: ${e.javaClass.simpleName}", e)
    }

    // 스토어 주소를 만들 수 없는 앱 번호는 뺀다. 이름은 App Store Connect에 적힌 이름이다(출시 전 앱도 온다)
    private fun appStoreConnectApp(app: JsonNode): AppStoreConnectApp? {
        val appId = app.text("id")?.takeIf(AppStoreLinkResolver.APP_ID::matches) ?: return null
        val attributes = app.path("attributes")
        return AppStoreConnectApp(
            appId,
            attributes.text("bundleId"),
            attributes.text("name")?.take(RelatedApp.MAX_NAME_LENGTH),
            AppStoreLinkResolver.storeUrl(appId),
        )
    }

    private fun invalid(reason: String, logMessage: String) = InvalidInputException(
        "App Store Connect 토큰을 받을 수 없습니다: $reason",
        "App Store Connect token refused: $logMessage",
        TOKEN_INVALID,
    )

    private fun unavailable(logMessage: String, cause: Throwable? = null) =
        UpstreamFailedException("App Store Connect 앱을 지금 불러올 수 없습니다. 잠시 뒤 다시 시도해 주세요", logMessage, cause)

    private fun JsonNode.text(field: String): String? =
        path(field).takeIf { it.isString }?.stringValue()?.trim()?.ifEmpty { null }

    companion object {
        // 서버가 Apple에 보내는 요청 줄. 클라이언트는 이 문자열 그대로를 JWT의 scope에 넣는다(docs/api/project.md)
        const val APPS_PATH = "/v1/apps?limit=200&fields[apps]=name,bundleId"
        const val APPS_REQUEST = "GET $APPS_PATH"

        private const val SCOPE_PREFIX = "GET /v1/apps"
        private const val AUDIENCE = "appstoreconnect-v1"
        private const val INDIVIDUAL_SUBJECT = "user"
        private val MAX_LIFETIME: Duration = Duration.ofMinutes(5)

        private const val TOKEN_INVALID = "APP_STORE_CONNECT_TOKEN_INVALID"
        private const val TOKEN_REJECTED = "APP_STORE_CONNECT_TOKEN_REJECTED"
    }
}
