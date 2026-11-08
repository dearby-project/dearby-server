package io.wid.dearby.adaptor.web.v1.auth

import io.wid.dearby.application.auth.GoogleCredential
import jakarta.validation.constraints.NotBlank

// 제공자별 로그인·연결 요청 본문(docs/api/auth.md). 로그인(POST /v1/auth/{제공자})과 연결(POST /v1/me/identities/{제공자})이 같은 모양을 쓴다.
// 핸들러는 @Valid로 형식만 본 뒤 sealed 증표(ProviderCredential)로 바꿔 넘긴다

data class GoogleSignInRequest(
    @field:NotBlank val idToken: String,
    @field:NotBlank val nonce: String,
) {
    fun toCredential() = GoogleCredential(idToken, nonce)
}
