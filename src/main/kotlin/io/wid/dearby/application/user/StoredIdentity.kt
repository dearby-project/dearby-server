package io.wid.dearby.application.user

import io.wid.dearby.application.user.required.IdentityProfile
import io.wid.dearby.domain.user.IdentityProvider
import java.time.OffsetDateTime

// 사용자에게 연결된 외부 계정(저장된 값)과 연결 시각
data class StoredIdentity(
    override val provider: IdentityProvider,
    override val subject: String,
    override val email: String?,
    override val displayName: String?,
    override val avatarUrl: String?,
    override val username: String?,
    val linkedAt: OffsetDateTime,
) : IdentityProfile
