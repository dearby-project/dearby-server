package io.wid.dearby.adaptor.web.v1.auth

import io.wid.dearby.application.auth.AppleIdTokenCredential
import io.wid.dearby.application.auth.AppleWebCredential
import io.wid.dearby.application.auth.DiscordCredential
import io.wid.dearby.application.auth.GoogleCredential
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.util.*

// 제공자별 로그인·연결 요청 본문(docs/api/auth.md). 로그인(POST /v1/auth/{제공자})과 연결(POST /v1/me/identities/{제공자})이 같은 모양을 쓴다.
// 핸들러는 @Valid로 형식만 본 뒤 sealed 증표(ProviderCredential)로 바꿔 넘긴다

data class GoogleSignInRequest(
    @field:NotBlank val idToken: String,
    @field:NotBlank val nonce: String,
) {
    fun toCredential() = GoogleCredential(idToken, nonce)
}

data class AppleSignInRequest(
    @field:NotBlank val idToken: String,
    @field:NotBlank val nonce: String,
    @field:Size(max = 1000) val code: String? = null,
    @field:Size(max = 200) val displayName: String? = null,
) {
    fun toCredential() = AppleIdTokenCredential(idToken, nonce, code, displayName)
}

// 애플 웹 방식(Android)의 마지막 단계: 콜백이 앱 주소로 돌려준 code와 앱이 만든 verifier
data class AppleWebExchangeRequest(
    val code: UUID,
    @field:NotBlank val verifier: String,
) {
    fun toCredential() = AppleWebCredential(code, verifier)
}

// codeVerifier는 RFC 7636 형식(영문·숫자와 - . _ ~ 로 된 43~128자)
data class DiscordSignInRequest(
    @field:NotBlank @field:Size(max = 512) val code: String,
    @field:Pattern(regexp = "^[A-Za-z0-9._~-]{43,128}$") val codeVerifier: String,
    @field:NotBlank val redirectUri: String,
) {
    fun toCredential() = DiscordCredential(code, codeVerifier, redirectUri)
}
