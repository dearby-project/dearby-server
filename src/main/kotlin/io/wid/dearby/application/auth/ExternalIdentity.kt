package io.wid.dearby.application.auth

import io.wid.dearby.application.user.required.IdentityProfile
import io.wid.dearby.domain.user.IdentityProvider

// 제공자가 서명한 증표로 확인한 외부 계정(IdentityVerifier가 돌려준다). user 쪽에는 공통 정보(IdentityProfile)로 넘기고,
// 제공자마다 다른 정보는 하위 타입에만 둔다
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

// 제공자가 준 이름을 저장할 모양으로: 앞뒤 공백을 지우고 200자(user_identities.display_name)까지, 비면 null
fun cleanDisplayName(value: String?): String? = value?.trim()?.take(200)?.ifEmpty { null }
