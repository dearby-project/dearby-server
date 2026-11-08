package io.wid.dearby.application.user

import io.wid.dearby.application.user.required.IdentityProfile
import io.wid.dearby.application.user.required.UserIdentityRepository
import io.wid.dearby.application.user.required.UserRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.IdentityProvider
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

// 연결 흐름: 로그인한 사용자에게 외부 계정을 연결·해제한다. 증표 확인(제공자 네트워크 호출)은 부르는 쪽이 트랜잭션 밖에서 끝낸 뒤 여기를 부른다
@Component
class LinkFlow(private val users: UserRepository, private val identities: UserIdentityRepository) {

    /**
     * 외부 계정을 연결한다. 이미 그 사용자에게 연결된 외부 계정이면 그대로 끝낸다. 동시에 연결해 저장하다 충돌해도 저장소가 같은 ConflictException을 던진다.
     * @throws ConflictException 다른 사용자에게 연결된 외부 계정일 때(IDENTITY_ALREADY_LINKED), 그 사용자에게 같은 제공자의 다른 계정이 있을 때(PROVIDER_ALREADY_LINKED)
     * @throws AuthenticationFailedException 사용자가 없을 때(토큰은 맞지만 계정이 지워졌다)
     */
    @Throws(ConflictException::class, AuthenticationFailedException::class)
    @Transactional
    fun link(userId: UserId, profile: IdentityProfile) {
        val owner = identities.findUserId(profile.provider, profile.subject)
        if (owner == userId) return
        if (owner != null) throw IdentityConflicts.identityAlreadyLinked(profile.provider)
        users.findById(userId) ?: throw AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: $userId")
        if (identities.findAllByUser(userId).any { it.provider == profile.provider }) {
            throw IdentityConflicts.providerAlreadyLinked(profile.provider)
        }
        identities.create(userId, profile)
    }

    /**
     * 연결을 끊고 끊은 외부 계정을 돌려준다. 사용자 행을 잠가 두 수단을 동시에 끊어 하나도 남지 않는 일을 막는다.
     * @throws ConflictException 마지막 로그인 수단일 때(LAST_SIGN_IN_METHOD)
     * @throws NotFoundException 그 제공자의 계정이 연결돼 있지 않을 때
     * @throws AuthenticationFailedException 사용자가 없을 때
     */
    @Throws(ConflictException::class, NotFoundException::class, AuthenticationFailedException::class)
    @Transactional
    fun unlink(userId: UserId, provider: IdentityProvider): StoredIdentity {
        if (!users.lockForUpdate(userId)) {
            throw AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: $userId")
        }
        val linked = identities.findAllByUser(userId)
        val target = linked.firstOrNull { it.provider == provider }
            ?: throw NotFoundException("연결된 계정이 없습니다", "No $provider identity for user $userId")
        if (linked.size <= 1) {
            throw ConflictException(
                "마지막 로그인 수단은 해제할 수 없습니다",
                "Last sign-in method for user $userId",
                IdentityConflicts.LAST_SIGN_IN_METHOD,
            )
        }
        identities.delete(provider, userId)
        return target
    }
}
