package io.wid.dearby.adaptor.identity

import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UpstreamFailedException
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.security.oauth2.jwt.JwtValidators
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.web.client.RestTemplate
import java.security.MessageDigest

// 외부 ID 토큰(디스코드·구글·애플) 확인에 함께 쓰는 것. 디코더는 빈으로 두지 않고 각 제공자 구현이 하나씩 가진다
// (리소스 서버가 서비스 access token 디코더로 잘못 집어 가지 않게, 2026-11-08 사용자 결정)

// RS256 서명(제공자 공개키 JWKS) + 만료 검사 + 제공자별 검사(발급자·대상). JWKS는 처음 쓸 때 받아 캐시하고(기동 때 네트워크를 쓰지 않는다)
// 받을 때 spring.http.clients 시간 제한을 쓴다
fun idTokenDecoder(
    jwkSetUri: String,
    requestFactory: ClientHttpRequestFactory,
    vararg validators: OAuth2TokenValidator<Jwt>,
): NimbusJwtDecoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri)
    .jwsAlgorithm(SignatureAlgorithm.RS256)
    .restOperations(RestTemplate(requestFactory))
    .build()
    .apply { setJwtValidator(DelegatingOAuth2TokenValidator(JwtValidators.createDefault(), *validators)) }

// 클레임 하나를 보는 검사기. 실패하면 invalid_token(설명 = 클레임 이름)
fun claimValidator(claim: String, accept: (Jwt) -> Boolean) = OAuth2TokenValidator<Jwt> { jwt ->
    if (accept(jwt)) {
        OAuth2TokenValidatorResult.success()
    } else {
        OAuth2TokenValidatorResult.failure(OAuth2Error("invalid_token", claim, null))
    }
}

// 형식·서명·클레임이 틀리면 401, 제공자 공개키를 받지 못하면 502. providerName은 응답 문장에 들어가는 이름(디스코드·구글·애플)
fun JwtDecoder.decodeIdToken(token: String, providerName: String): Jwt = try {
    decode(token)
} catch (e: BadJwtException) {
    throw AuthenticationFailedException(
        "$providerName 로그인을 확인하지 못했습니다",
        "$providerName ID token rejected: ${e.message}",
        cause = e,
    )
} catch (e: JwtException) {
    throw UpstreamFailedException(
        "$providerName 로그인을 지금 확인할 수 없습니다. 잠시 뒤 다시 시도해 주세요",
        "$providerName ID token not verified: ${e.message}",
        cause = e,
    )
}

// nonce 클레임이 서버가 발급한 값과 같아야 한다(해시하지 않은 값 그대로, 상수 시간 비교)
fun Jwt.requireNonce(nonce: String, providerName: String) {
    val claimed = getClaimAsString("nonce")
    if (claimed == null || !MessageDigest.isEqual(claimed.toByteArray(), nonce.toByteArray())) {
        throw AuthenticationFailedException("$providerName 로그인을 확인하지 못했습니다", "$providerName ID token nonce mismatch")
    }
}

fun Jwt.requireSubject(providerName: String): String = subject?.takeIf { it.isNotBlank() }
    ?: throw AuthenticationFailedException("$providerName 로그인을 확인하지 못했습니다", "$providerName ID token without sub")

// 제공자가 준 이름을 저장할 모양으로: 앞뒤 공백을 지우고 저장 칸 길이(200자)까지, 비면 null
fun cleanDisplayName(value: String?): String? = value?.trim()?.take(MAX_DISPLAY_NAME)?.ifEmpty { null }

private const val MAX_DISPLAY_NAME = 200 // user_identities.display_name
