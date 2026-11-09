package io.wid.dearby.application.user.required

import io.wid.dearby.application.user.StoredIdentity
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.IdentityProvider

// 외부 계정(provider, subject)과 사용자의 연결 저장소. 구현은 adaptor/persistence
interface UserIdentityRepository {

    fun findUserId(provider: IdentityProvider, subject: String): UserId?

    /**
     * 연결을 저장한다. 유일 키 충돌은 IdentityConflicts의 코드로 바꿔 던진다.
     * @throws ConflictException 같은 외부 계정이 이미 있을 때(IDENTITY_ALREADY_LINKED), 그 사용자에게 같은 제공자의 다른 계정이 있을 때(PROVIDER_ALREADY_LINKED)
     */
    @Throws(ConflictException::class)
    fun create(userId: UserId, profile: IdentityProfile)

    // 다시 로그인하거나 다시 연결한 외부 계정의 이름·이메일·사진·사용자 이름을 profile의 값으로 바꾸고 주인을 돌려준다.
    // profile.unsentFields에 든 항목은 저장된 값을 그대로 둔다. 없는 외부 계정이면 null
    fun updateProfile(profile: IdentityProfile): UserId?

    fun findAllByUser(userId: UserId): List<StoredIdentity>

    // 그 사용자에게 연결된 provider 계정을 끊는다. 없었으면 false
    fun delete(provider: IdentityProvider, userId: UserId): Boolean
}
