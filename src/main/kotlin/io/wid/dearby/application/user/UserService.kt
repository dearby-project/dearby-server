package io.wid.dearby.application.user

import io.wid.dearby.application.user.required.IdentityProfile
import io.wid.dearby.application.user.required.UserIdentityRepository
import io.wid.dearby.application.user.required.UserRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

// 계정과 외부 계정: 사용자 찾기·가입·삭제. 프로필은 다루지 않는다.
// '만들다가 중복이면 다시 찾기'는 부르는 쪽(AuthService)이 한다. 이 클래스 안에서 서로 부르면 프록시를 거치지 않아 트랜잭션이 적용되지 않고,
// 중복 오류가 난 트랜잭션 안에서 다시 찾으면 PostgreSQL이 거절하기 때문이다
@Service
class UserService(private val users: UserRepository, private val identities: UserIdentityRepository) {

    @Transactional(readOnly = true)
    fun findById(id: UserId): User? = users.findById(id)

    // 외부 계정에 연결된 사용자. 처음 보는 외부 계정이면 null
    @Transactional(readOnly = true)
    fun findByIdentity(profile: IdentityProfile): User? =
        identities.findUserId(profile.provider, profile.subject)?.let(users::findById)

    /**
     * 가입일과 연결된 로그인 수단.
     * @throws AuthenticationFailedException 토큰은 맞지만 계정이 지워졌을 때(401)
     */
    @Throws(AuthenticationFailedException::class)
    @Transactional(readOnly = true)
    fun summary(userId: UserId): AccountSummary {
        val createdAt = users.findCreatedAt(userId)
            ?: throw AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: $userId")
        return AccountSummary(createdAt, identities.findAllByUser(userId).map { it.provider }.toSet())
    }

    // 연결된 외부 계정(제공자 이름순)
    @Transactional(readOnly = true)
    fun identities(userId: UserId): List<StoredIdentity> = identities.findAllByUser(userId).sortedBy { it.provider }

    /**
     * 처음 보는 외부 계정으로 사용자(USER)와 연결을 한 트랜잭션에 만든다.
     * @throws ConflictException 같은 외부 계정이 이미 있을 때(IDENTITY_ALREADY_LINKED, 동시에 처음 로그인한 경우)
     */
    @Throws(ConflictException::class)
    @Transactional
    fun createWithIdentity(profile: IdentityProfile): User {
        val user = User(UUID.randomUUID(), listOf(UserRole.USER))
        users.create(user)
        identities.create(user.id, profile)
        return user
    }

    // 사용자와 딸린 행(역할·외부 로그인 연결·refresh token·애플 토큰)을 지운다. 없는 사용자여도 그대로 끝낸다
    @Transactional
    fun delete(userId: UserId) = users.delete(userId)
}
