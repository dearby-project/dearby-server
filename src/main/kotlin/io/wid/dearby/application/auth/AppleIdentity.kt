package io.wid.dearby.application.auth

import io.wid.dearby.application.auth.required.ExternalIdentity
import io.wid.dearby.domain.user.IdentityProvider

// 애플: email은 받은 그대로(가린 이메일일 수 있다), 이름은 첫 인가 때만 온다. clientId는 토큰을 받은 앱(번들 ID 또는 Services ID),
// refreshToken은 authorization code를 바꿔 받은 애플 토큰(애플 토큰 저장소에 두었다가 연결 해제·계정 삭제 때 폐기, 키가 없거나 교환이 실패하면 없다)
data class AppleIdentity(
    override val subject: String,
    override val email: String?,
    override val displayName: String?,
    val clientId: String,
    val refreshToken: String?,
) : ExternalIdentity {
    override val provider: IdentityProvider get() = IdentityProvider.APPLE
    override val avatarUrl: String? get() = null
}
