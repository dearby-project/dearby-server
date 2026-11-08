package io.wid.dearby.application.auth

import io.wid.dearby.domain.user.IdentityProvider

// 간편 로그인 증표: 클라이언트가 제공자에게 받아 보내는 값. 제공자마다 모양이 달라 나눈다.
// 로그인(POST /v1/auth/{provider})과 연결(POST /v1/me/identities/{provider})의 요청 본문이 같다
sealed interface ProviderCredential {
    val provider: IdentityProvider
}

// 구글: 앱의 구글 SDK가 받은 ID 토큰과 POST /v1/auth/google/nonce가 준 nonce(그 토큰의 nonce 클레임과 같아야 한다)
data class GoogleCredential(val idToken: String, val nonce: String) : ProviderCredential {
    override val provider: IdentityProvider get() = IdentityProvider.GOOGLE
}
