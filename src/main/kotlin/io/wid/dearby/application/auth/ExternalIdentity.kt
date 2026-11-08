package io.wid.dearby.application.auth

import io.wid.dearby.application.user.required.IdentityProfile
import io.wid.dearby.domain.user.IdentityProvider

// 제공자가 서명한 증표로 확인한 외부 계정(LoginProvider.verify가 돌려준다). user 쪽에는 공통 정보(IdentityProfile)로 넘기고,
// 제공자마다 다른 정보(애플 clientId·refreshToken)는 하위 타입에만 둔다
sealed interface ExternalIdentity : IdentityProfile

// 구글: sub, 인증된 email, name, picture
data class GoogleIdentity(
    override val subject: String,
    override val email: String?,
    override val displayName: String?,
    override val avatarUrl: String?,
) : ExternalIdentity {
    override val provider: IdentityProvider get() = IdentityProvider.GOOGLE
}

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

// 디스코드: id_token의 sub(사용자 id), /users/@me의 인증된 email, global_name 또는 username, 아바타 주소
data class DiscordIdentity(
    override val subject: String,
    override val email: String?,
    override val displayName: String?,
    override val avatarUrl: String?,
) : ExternalIdentity {
    override val provider: IdentityProvider get() = IdentityProvider.DISCORD
}

// 제공자가 준 이름을 저장할 모양으로: 앞뒤 공백을 지우고 저장 칸 길이(200자)까지, 비면 null
fun cleanDisplayName(value: String?): String? = value?.trim()?.take(MAX_DISPLAY_NAME)?.ifEmpty { null }

private const val MAX_DISPLAY_NAME = 200 // user_identities.display_name
