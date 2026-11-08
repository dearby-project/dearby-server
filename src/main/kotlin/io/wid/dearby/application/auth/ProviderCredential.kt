package io.wid.dearby.application.auth

import io.wid.dearby.domain.user.IdentityProvider
import java.util.UUID

// 간편 로그인 증표: 클라이언트가 제공자에게 받아 보내는 값. 제공자마다 모양이 달라 나눈다.
// 로그인(POST /v1/auth/{provider})과 연결(POST /v1/me/identities/{provider})의 요청 본문이 같다
sealed interface ProviderCredential {
    val provider: IdentityProvider
}

// 구글: 앱의 구글 SDK가 받은 ID 토큰과 POST /v1/auth/google/nonce가 준 nonce(그 토큰의 nonce 클레임과 같아야 한다)
data class GoogleCredential(val idToken: String, val nonce: String) : ProviderCredential {
    override val provider: IdentityProvider get() = IdentityProvider.GOOGLE
}

// 애플: identity token 그대로(iOS·Apple JS) 또는 웹 방식(Android) 콜백을 거친 결과
sealed interface AppleCredential : ProviderCredential {
    override val provider: IdentityProvider get() = IdentityProvider.APPLE
}

// idToken은 애플 identity token, nonce는 POST /v1/auth/apple/nonce가 준 값(인가 요청에 그대로 넣는다),
// code는 authorization code(애플 토큰으로 바꿔 두었다가 연결 해제·계정 삭제 때 폐기), displayName은 첫 인가 때만 오는 이름
data class AppleIdTokenCredential(
    val idToken: String,
    val nonce: String,
    val code: String? = null,
    val displayName: String? = null,
) : AppleCredential

// 웹 방식: 콜백이 앱 주소로 돌려준 1회용 code와 앱이 만든 verifier(web/start에 보낸 해시의 원래 값)
data class AppleWebCredential(val code: UUID, val verifier: String) : AppleCredential

// 디스코드: 디스코드가 redirectUri로 돌려준 인가 코드, 인가 요청의 code_challenge(S256)를 만든 원래 값,
// 인가 요청에 쓴 주소 그대로(DISCORD_REDIRECT_URIS 중 하나)
data class DiscordCredential(val code: String, val codeVerifier: String, val redirectUri: String) : ProviderCredential {
    override val provider: IdentityProvider get() = IdentityProvider.DISCORD
}
