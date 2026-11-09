package io.wid.dearby.domain.user

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.UserId
import java.time.OffsetDateTime

// 사용자. roles는 저장된 역할(USER·ADMIN)이고 deletedAt은 탈퇴한 시각이다(복구하면 비운다, #22).
// access token에서 만든 User(UserArgumentResolver)는 토큰의 역할을 roles로 갖고 deletedAt을 모른다.
// 2026-11-09 사용자 결정(#22): 탈퇴하면 30일 동안 같은 계정으로 로그인해 복구하거나 그 연결을 끊을 수 있다. 그 사이 토큰·로그인 응답에는 DELETED만 실어
// 복구·연결 해제 밖의 API를 막는다(403). 30일이 지나면 그 계정으로는 로그인하지 않는다(연결을 떼어 내고 새 계정을 만든다)
data class User(val id: UserId, val roles: List<UserRole>, val deletedAt: OffsetDateTime? = null) {

    // 토큰과 로그인 응답에 싣는 역할: 탈퇴한 계정은 DELETED 하나뿐이다
    val grantedRoles: List<UserRole> get() = if (deletedAt == null) roles else listOf(UserRole.DELETED)

    // 탈퇴한 계정. 이미 탈퇴했으면 그대로다(탈퇴 시각을 바꾸지 않는다)
    fun withdraw(at: OffsetDateTime): User = if (deletedAt != null) this else copy(deletedAt = at)

    // 복구 기간(탈퇴 뒤 30일)이 지난 탈퇴 계정. 로그인·refresh에 쓰지 않는다
    fun expired(at: OffsetDateTime): Boolean = deletedAt?.let { !at.isBefore(it + Retention.RESTORE) } ?: false

    /**
     * 복구한 계정. 탈퇴하지 않았으면 그대로다(다시 불러도 된다). linkedCount는 지금 살아 있는 연결 수(application이 센다):
     * 탈퇴한 사이에 연결을 모두 끊었으면 복구해도 다시 로그인할 수 없어 막는다.
     * @throws ConflictException 복구 기간이 지났을 때(RESTORE_PERIOD_EXPIRED), 남은 연결이 없을 때(NO_SIGN_IN_METHOD)
     */
    @Throws(ConflictException::class)
    fun restore(at: OffsetDateTime, linkedCount: Int): User {
        if (deletedAt == null) return this
        if (expired(at)) {
            throw ConflictException("복구할 수 있는 기간이 지났습니다", "Restore period expired: $id", RESTORE_PERIOD_EXPIRED)
        }
        if (linkedCount == 0) {
            throw ConflictException("연결된 로그인이 없어 복구할 수 없습니다", "No sign-in method left: $id", NO_SIGN_IN_METHOD)
        }
        return copy(deletedAt = null)
    }

    // 연결 하나를 끊을 수 있는지. 마지막 로그인 수단은 끊지 않지만 탈퇴한 계정은 마지막 연결도 끊는다(복구하지 않기)
    fun canUnlink(linkedCount: Int): Boolean = deletedAt != null || linkedCount > 1

    companion object {
        const val RESTORE_PERIOD_EXPIRED = "RESTORE_PERIOD_EXPIRED"
        const val NO_SIGN_IN_METHOD = "NO_SIGN_IN_METHOD"
    }
}
