package io.wid.dearby.application.user

import io.wid.dearby.application.user.required.IdentityProfile
import io.wid.dearby.application.user.required.UserIdentityRepository
import io.wid.dearby.application.user.required.UserRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.IdentityProvider
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.util.UUID

// 계정과 외부 계정: 사용자 찾기·가입·삭제, 로그인한 사용자에게 외부 계정 연결·해제. 프로필은 다루지 않는다.
// 증표 확인(제공자 네트워크 호출)은 부르는 쪽(AuthService)이 트랜잭션 밖에서 끝낸 뒤 여기를 부른다.
// '만들다가 중복이면 다시 찾기'도 부르는 쪽이 한다. 이 클래스 안에서 서로 부르면 프록시를 거치지 않아 트랜잭션이 적용되지 않고,
// 중복 오류가 난 트랜잭션 안에서 다시 찾으면 PostgreSQL이 거절하기 때문이다
@Service
class UserService(
    private val userRepository: UserRepository,
    private val userIdentityRepository: UserIdentityRepository,
) {

    @Transactional(readOnly = true)
    fun findById(id: UserId): User? = userRepository.findById(id)

    // 다시 로그인한 외부 계정의 주인. 그 연결의 이름·이메일·사진을 이번에 받은 값으로 바꾸고, 받지 않은 항목(IdentityProfile.unsentFields)은
    // 그대로 둔다. 처음 보는 외부 계정이면 null
    @Transactional
    fun refreshIdentity(profile: IdentityProfile): User? =
        userIdentityRepository.updateProfile(profile)?.let(userRepository::findById)

    /**
     * 사용자(id·역할). 역할은 토큰이 아니라 지금 DB에 있는 값이다.
     * @throws AuthenticationFailedException 토큰은 맞지만 계정이 지워졌을 때(401)
     */
    @Throws(AuthenticationFailedException::class)
    @Transactional(readOnly = true)
    fun get(userId: UserId): User = userRepository.findById(userId) ?: throw userNotFound(userId)

    /**
     * 가입 시각(users.created_at).
     * @throws AuthenticationFailedException 토큰은 맞지만 계정이 지워졌을 때(401)
     */
    @Throws(AuthenticationFailedException::class)
    @Transactional(readOnly = true)
    fun createdAt(userId: UserId): OffsetDateTime = userRepository.findCreatedAt(userId) ?: throw userNotFound(userId)

    // 연결된 외부 계정(제공자 이름순)
    @Transactional(readOnly = true)
    fun identities(userId: UserId): List<StoredIdentity> =
        userIdentityRepository.findAllByUser(userId).sortedBy { it.provider }

    /**
     * 처음 보는 외부 계정으로 사용자(USER)와 연결을 한 트랜잭션에 만든다.
     * @throws ConflictException 같은 외부 계정이 이미 있을 때(IDENTITY_ALREADY_LINKED, 동시에 처음 로그인한 경우)
     */
    @Throws(ConflictException::class)
    @Transactional
    fun createWithIdentity(profile: IdentityProfile): User {
        val user = User(UUID.randomUUID(), listOf(UserRole.USER))
        userRepository.create(user)
        userIdentityRepository.create(user.id, profile)
        return user
    }

    /**
     * 로그인한 사용자에게 외부 계정을 연결한다. 이미 그 사용자에게 연결된 외부 계정이면 로그인 때처럼 그 연결의 이름·이메일·사진만
     * 이번에 받은 값으로 바꾸고(받지 않은 항목은 그대로) 끝낸다. 연결 시각은 그대로다.
     * 동시에 연결해 저장하다 충돌해도 저장소가 같은 ConflictException을 던진다.
     * @throws ConflictException 다른 사용자에게 연결된 외부 계정일 때(IDENTITY_ALREADY_LINKED), 그 사용자에게 같은 제공자의 다른 계정이 있을 때(PROVIDER_ALREADY_LINKED)
     * @throws AuthenticationFailedException 사용자가 없을 때(토큰은 맞지만 계정이 지워졌다)
     */
    @Throws(ConflictException::class, AuthenticationFailedException::class)
    @Transactional
    fun link(userId: UserId, profile: IdentityProfile) {
        val owner = userIdentityRepository.findUserId(profile.provider, profile.subject)
        if (owner == userId) {
            userIdentityRepository.updateProfile(profile)
            return
        }
        if (owner != null) throw IdentityConflicts.identityAlreadyLinked(profile.provider)
        userRepository.findById(userId) ?: throw userNotFound(userId)
        if (userIdentityRepository.findAllByUser(userId).any { it.provider == profile.provider }) {
            throw IdentityConflicts.providerAlreadyLinked(profile.provider)
        }
        userIdentityRepository.create(userId, profile)
    }

    /**
     * 연결을 끊는다. 사용자 행을 잠가 두 수단을 동시에 끊어 하나도 남지 않는 일을 막는다.
     * @throws ConflictException 마지막 로그인 수단일 때(LAST_SIGN_IN_METHOD)
     * @throws NotFoundException 그 제공자의 계정이 연결돼 있지 않을 때
     * @throws AuthenticationFailedException 사용자가 없을 때
     */
    @Throws(ConflictException::class, NotFoundException::class, AuthenticationFailedException::class)
    @Transactional
    fun unlink(userId: UserId, provider: IdentityProvider) {
        if (!userRepository.lockForUpdate(userId)) throw userNotFound(userId)
        val linked = userIdentityRepository.findAllByUser(userId)
        if (linked.none { it.provider == provider }) {
            throw NotFoundException("연결된 계정이 없습니다", "No $provider identity for user $userId")
        }
        if (linked.size <= 1) {
            throw ConflictException(
                "마지막 로그인 수단은 해제할 수 없습니다",
                "Last sign-in method for user $userId",
                IdentityConflicts.LAST_SIGN_IN_METHOD,
            )
        }
        userIdentityRepository.delete(provider, userId)
    }

    // 사용자와 딸린 행(역할·외부 로그인 연결·refresh token·제공자 토큰)을 지운다. 없는 사용자여도 그대로 끝낸다
    @Transactional
    fun delete(userId: UserId) = userRepository.delete(userId)

    private fun userNotFound(userId: UserId) = AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: $userId")
}
