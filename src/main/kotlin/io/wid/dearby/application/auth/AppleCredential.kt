package io.wid.dearby.application.auth

import io.wid.dearby.application.auth.required.ProviderCredential
import io.wid.dearby.domain.user.IdentityProvider
import java.util.UUID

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
