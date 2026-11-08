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

    fun findAllByUser(userId: UserId): List<StoredIdentity>

    // 그 사용자에게 연결된 provider 계정을 끊는다. 없었으면 false
    fun delete(provider: IdentityProvider, userId: UserId): Boolean
}
