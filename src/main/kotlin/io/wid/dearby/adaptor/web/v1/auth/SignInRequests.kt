package io.wid.dearby.adaptor.web.v1.auth

import io.wid.dearby.application.auth.AppleIdTokenCredential
import io.wid.dearby.application.auth.AppleWebCredential
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.util.UUID

// 애플 로그인·연결 요청 본문(docs/api/auth.md). 로그인(POST /v1/auth/apple…)과 연결(POST /v1/me/identities/apple…)이 같은 모양을 쓴다.
// 핸들러는 @Valid로 형식만 본 뒤 애플 증표로 바꿔 넘긴다. 구글·디스코드는 그 제공자의 증표 타입이 곧 요청 본문이다

data class AppleSignInRequest(
    @field:NotBlank val idToken: String,
    @field:NotBlank val nonce: String,
    @field:Size(max = 1000) val code: String? = null,
    @field:Size(max = 200) val displayName: String? = null,
) {
    fun toCredential() = AppleIdTokenCredential(idToken, nonce, code, displayName)
}

// 애플 웹 방식(Android)의 마지막 단계: 콜백이 앱 주소로 돌려준 code와 앱이 만든 verifier
data class AppleWebExchangeRequest(val code: UUID, @field:NotBlank val verifier: String) {
    fun toCredential() = AppleWebCredential(code, verifier)
}
