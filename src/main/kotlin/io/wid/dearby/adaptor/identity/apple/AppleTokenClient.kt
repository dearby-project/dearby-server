package io.wid.dearby.adaptor.identity.apple

import com.nimbusds.jose.JOSEException
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.ECDSASigner
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import org.slf4j.LoggerFactory
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.interfaces.ECPrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Instant
import java.util.Base64
import java.util.Date

// 애플 토큰 엔드포인트: authorization code를 애플 refresh token으로 바꾸고, 보관한 토큰을 폐기한다.
// client secret은 .p8 키로 서명한 ES256 JWT(iss = 팀 ID, sub = client_id, 5분). 토큰·응답 본문은 로그에 남기지 않는다
@Component
class AppleTokenClient(private val appleProperties: AppleProperties, restClientBuilder: RestClient.Builder) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val http = restClientBuilder.baseUrl(appleProperties.apiBaseUrl).build()

    // 키 파일은 처음 쓸 때 한 번 읽는다. 설정이 없거나 읽지 못하면 null이고 토큰을 받지도 폐기하지도 않는다(기동·로그인은 막지 않는다)
    private val key: ECPrivateKey? by lazy { loadKey() }

    // authorization code를 애플 refresh token으로 바꾼다. 키가 없거나 실패하면 null(로그인은 막지 않는다).
    // redirect_uri는 인가 요청에 넣은 값 그대로이고 넣지 않았으면 보내지 않는다(애플 "Generate and validate tokens").
    // Apple JS(웹)는 그 값을 redirectUri로 보낸다(#44). 없으면 Services ID의 code는 웹 방식(Android)의 서버 콜백 주소, iOS는 보내지 않는다
    fun refreshToken(authorizationCode: String, clientId: String, redirectUri: String? = null): String? {
        val secret = clientSecret(clientId)
            ?: return null.also { log.warn("Apple key not configured; Apple refresh token not stored") }
        val form = form(clientId, secret, "code" to authorizationCode, "grant_type" to "authorization_code")
        (redirectUri ?: appleProperties.callbackUrl.takeIf { clientId == appleProperties.servicesId })
            ?.let { form.add("redirect_uri", it) }
        return try {
            http.post().uri("/auth/token").contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
                .retrieve().body(JsonNode::class.java)?.path("refresh_token")?.asString(null)
        } catch (e: RestClientException) {
            log.warn("Apple token exchange failed: {}", status(e))
            null
        }
    }

    // 보관한 애플 refresh token을 폐기한다. 키가 없거나 실패하면 false(해제·삭제는 막지 않는다)
    fun revoke(refreshToken: String, clientId: String): Boolean {
        val secret = clientSecret(clientId) ?: return false
        return try {
            http.post().uri("/auth/revoke").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form(clientId, secret, "token" to refreshToken, "token_type_hint" to "refresh_token"))
                .retrieve().toBodilessEntity()
            true
        } catch (e: RestClientException) {
            log.warn("Apple token revoke failed: {}", status(e))
            false
        }
    }

    private fun clientSecret(clientId: String): String? {
        val key = key ?: return null
        val now = Instant.now()
        val claims = JWTClaimsSet.Builder()
            .issuer(appleProperties.teamId)
            .subject(clientId)
            .audience(AUDIENCE)
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plusSeconds(300)))
            .build()
        // 키가 P-256이 아니면 서명하지 못한다. 그때도 로그인·해제는 막지 않는다
        return try {
            SignedJWT(JWSHeader.Builder(JWSAlgorithm.ES256).keyID(appleProperties.keyId).build(), claims)
                .apply { sign(ECDSASigner(key)) }.serialize()
        } catch (e: JOSEException) {
            log.warn("Apple client secret not signed: {}", e.javaClass.simpleName)
            null
        }
    }

    // 키를 읽다 무엇이 틀리든(경로·형식·알고리즘) 애플 토큰 교환·폐기만 끄고 서버는 그대로 뜬다
    @Suppress("TooGenericExceptionCaught")
    private fun loadKey(): ECPrivateKey? {
        val path = appleProperties.privateKeyPath?.takeIf { it.isNotBlank() } ?: return null
        if (appleProperties.teamId.isNullOrBlank() || appleProperties.keyId.isNullOrBlank()) return null
        return try {
            val pem = Files.readString(Path.of(path)).replace(Regex("-----[A-Z ]+-----|\\s"), "")
            KeyFactory.getInstance("EC")
                .generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem))) as ECPrivateKey
        } catch (e: Exception) {
            // 경로가 이 기기에 없거나(예: 컨테이너 경로) 형식이 다르다. 경로 값은 로그에 남기지 않는다
            log.warn(
                "Apple private key (APPLE_PRIVATE_KEY_PATH) unreadable: {}; Apple token exchange and revocation are off",
                e.javaClass.simpleName,
            )
            null
        }
    }

    private fun form(clientId: String, secret: String, vararg values: Pair<String, String>) =
        LinkedMultiValueMap<String, String>().apply {
            add("client_id", clientId)
            add("client_secret", secret)
            values.forEach { (name, value) -> add(name, value) }
        }

    private fun status(e: RestClientException) =
        (e as? RestClientResponseException)?.statusCode?.value() ?: e.javaClass.simpleName

    private companion object {
        const val AUDIENCE = "https://appleid.apple.com"
    }
}
