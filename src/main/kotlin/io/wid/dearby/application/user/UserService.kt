package io.wid.dearby.application.user

import io.wid.dearby.application.user.required.IdentityProfile
import io.wid.dearby.application.user.required.UserIdentityRepository
import io.wid.dearby.application.user.required.UserRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.IdentityProvider
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.util.UUID

// 계정과 외부 계정: 사용자 찾기·가입·탈퇴·복구, 로그인한 사용자에게 외부 계정 연결·해제, 지운 것 파기. 프로필은 다루지 않는다.
// 증표 확인(제공자 네트워크 호출)은 부르는 쪽(AuthService)이 트랜잭션 밖에서 끝낸 뒤 여기를 부른다.
// '만들다가 중복이면 다시 찾기'도 부르는 쪽이 한다. 이 클래스 안에서 서로 부르면 프록시를 거치지 않아 트랜잭션이 적용되지 않고,
// 중복 오류가 난 트랜잭션 안에서 다시 찾으면 PostgreSQL이 거절하기 때문이다.
// 탈퇴는 계정 행에 탈퇴 시각만 찍고 30일 동안 복구할 수 있다(2026-11-09 사용자 결정, #22). 끊은 연결은 보관만 하고 찾지 않는다
// 계정 하나의 처음부터 끝(가입·연결·탈퇴·복구·파기)을 한 곳에 두려고 공개 함수 수 제한을 넘긴다
@Suppress("TooManyFunctions")
@Service
class UserService(
    private val userRepository: UserRepository,
    private val userIdentityRepository: UserIdentityRepository,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(readOnly = true)
    fun findById(id: UserId): User? = userRepository.findById(id)

    // 다시 로그인한 외부 계정의 주인(탈퇴한 계정일 수 있다). 그 연결의 이름·이메일·사진을 이번에 받은 값으로 바꾸고, 받지 않은 항목
    // (IdentityProfile.unsentFields)은 그대로 둔다. 복구 기간이 지난 탈퇴 계정이면 곧 떼어 낼 연결이라 바꾸지 않는다. 처음 보는 외부 계정이면 null
    @Transactional
    fun refreshIdentity(profile: IdentityProfile, at: OffsetDateTime): User? {
        val user = userIdentityRepository.findUserId(profile.provider, profile.subject)?.let(userRepository::findById)
            ?: return null
        if (!user.expired(at)) userIdentityRepository.updateProfile(profile)
        return user
    }

    /**
     * 사용자(id·역할). 역할은 토큰이 아니라 지금 DB에 있는 값이다.
     * @throws AuthenticationFailedException 토큰은 맞지만 계정이 지워졌을 때(401)
     */
    @Throws(AuthenticationFailedException::class)
    @Transactional(readOnly = true)
    fun get(userId: UserId): User = userRepository.findById(userId) ?: throw userNotFound(userId)

    // 연결된 외부 계정(제공자 이름순). 끊거나 떼어 낸 연결은 빠진다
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
     * 복구 기간이 지났지만 아직 떼어 내지 않은 탈퇴 계정의 연결도 다른 사용자의 것으로 본다(하루 한 번 작업이 떼어 낼 때까지).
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
     * 연결을 끊는다(끊은 연결은 보관만 하고 30일 뒤 지운다). 사용자 행을 잠가 두 수단을 동시에 끊어 하나도 남지 않는 일을 막는다.
     * 탈퇴한 계정은 마지막 연결도 끊는다(복구하지 않기, User.canUnlink): 그 뒤 같은 외부 계정으로 로그인하면 새 계정이다.
     * @throws ConflictException 마지막 로그인 수단일 때(LAST_SIGN_IN_METHOD)
     * @throws NotFoundException 그 제공자의 계정이 연결돼 있지 않을 때
     * @throws AuthenticationFailedException 사용자가 없을 때
     */
    @Throws(ConflictException::class, NotFoundException::class, AuthenticationFailedException::class)
    @Transactional
    fun unlink(userId: UserId, provider: IdentityProvider, at: OffsetDateTime) {
        val user = userRepository.findForUpdate(userId) ?: throw userNotFound(userId)
        val linked = userIdentityRepository.findAllByUser(userId)
        if (linked.none { it.provider == provider }) {
            throw NotFoundException("연결된 계정이 없습니다", "No $provider identity for user $userId")
        }
        if (!user.canUnlink(linked.size)) {
            throw ConflictException(
                "마지막 로그인 수단은 해제할 수 없습니다",
                "Last sign-in method for user $userId",
                IdentityConflicts.LAST_SIGN_IN_METHOD,
            )
        }
        userIdentityRepository.delete(provider, userId, at)
    }

    // 탈퇴: 계정 행에 탈퇴 시각을 찍는다(User.withdraw). 연결·프로필·프로젝트는 그대로 두어 30일 안에 복구할 수 있다.
    // 없는 사용자이거나 이미 탈퇴했으면 그대로 끝낸다
    @Transactional
    fun withdraw(userId: UserId, at: OffsetDateTime) {
        val user = userRepository.findForUpdate(userId) ?: return
        val withdrawn = user.withdraw(at)
        if (withdrawn != user) userRepository.updateDeletedAt(withdrawn)
    }

    /**
     * 복구: 탈퇴 시각을 비운다(User.restore). 탈퇴하지 않은 계정이면 그대로 돌려준다.
     * @throws ConflictException 복구 기간이 지났을 때(RESTORE_PERIOD_EXPIRED), 연결이 하나도 남지 않았을 때(NO_SIGN_IN_METHOD)
     * @throws AuthenticationFailedException 사용자가 없을 때
     */
    @Throws(ConflictException::class, AuthenticationFailedException::class)
    @Transactional
    fun restore(userId: UserId, at: OffsetDateTime): User {
        val user = userRepository.findForUpdate(userId) ?: throw userNotFound(userId)
        val restored = user.restore(at, userIdentityRepository.findAllByUser(userId).size)
        if (restored != user) userRepository.updateDeletedAt(restored)
        return restored
    }

    // 복구 기간이 지났는데 아직 떼어 내지 않은 연결이 있는 탈퇴 계정
    @Transactional(readOnly = true)
    fun expiredWithIdentities(at: OffsetDateTime): List<UserId> =
        userIdentityRepository.findUserIdsToDetach(at - Retention.RESTORE)

    // 그 사용자의 연결을 모두 떼어 낸다. 복구 기간이 지난 탈퇴 계정에 쓰고, 그 뒤 같은 외부 계정으로 로그인하면 새 계정이다
    @Transactional
    fun detachIdentities(userId: UserId, at: OffsetDateTime) = userIdentityRepository.detachAll(userId, at)

    // 하루 한 번 파기(#22): 복구 기간이 지난 탈퇴 계정의 연결 내용(이메일·이름·사진·사용자 이름), 계정을 둔 채 끊은 지 30일 지난 연결,
    // 탈퇴한 지 2년 지난 계정 행(딸린 행은 FK로 함께)
    @Transactional
    fun destroyExpired(at: OffsetDateTime) {
        val erased = userIdentityRepository.eraseWithdrawnBefore(at - Retention.RESTORE)
        val unlinked = userIdentityRepository.deleteUnlinkedBefore(at - Retention.DELETED_ITEM)
        val users = userRepository.deleteWithdrawnBefore(at - Retention.RECORD)
        log.info(
            "Retention users: erased {} identities, deleted {} unlinked identities, {} users",
            erased,
            unlinked,
            users,
        )
    }

    private fun userNotFound(userId: UserId) = AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: $userId")
}
