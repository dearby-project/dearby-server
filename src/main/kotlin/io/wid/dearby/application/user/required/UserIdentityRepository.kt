package io.wid.dearby.application.user.required

import io.wid.dearby.application.user.StoredIdentity
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.IdentityProvider
import java.time.OffsetDateTime

// 외부 계정(provider, subject)과 사용자의 연결 저장소. 구현은 adaptor/persistence.
// 끊거나 떼어 낸 연결(deleted_at)은 보관만 하고 찾기·고치기에서 빼므로 같은 외부 계정을 새로 연결할 수 있다(#22)
interface UserIdentityRepository {

    // 그 외부 계정이 지금 연결된 사용자(탈퇴한 사용자일 수 있다)
    fun findUserId(provider: IdentityProvider, subject: String): UserId?

    /**
     * 연결을 저장한다. 유일 키 충돌은 IdentityConflicts의 코드로 바꿔 던진다.
     * @throws ConflictException 같은 외부 계정이 이미 있을 때(IDENTITY_ALREADY_LINKED), 그 사용자에게 같은 제공자의 다른 계정이 있을 때(PROVIDER_ALREADY_LINKED)
     */
    @Throws(ConflictException::class)
    fun create(userId: UserId, profile: IdentityProfile)

    // 다시 로그인하거나 다시 연결한 외부 계정의 이름·이메일·사진·사용자 이름을 profile의 값으로 바꾼다.
    // profile.unsentFields에 든 항목은 저장된 값을 그대로 둔다
    fun updateProfile(profile: IdentityProfile)

    fun findAllByUser(userId: UserId): List<StoredIdentity>

    // 그 사용자에게 연결된 provider 계정을 끊는다(at에 끊은 것으로 표시). 없었으면 false
    fun delete(provider: IdentityProvider, userId: UserId, at: OffsetDateTime): Boolean

    // 그 사용자의 연결을 모두 떼어 낸다(at에 끊은 것으로 표시). 복구 기간이 지난 탈퇴 계정에 쓴다
    fun detachAll(userId: UserId, at: OffsetDateTime)

    // withdrawnBefore 전에 탈퇴했는데 아직 떼어 내지 않은 연결이 있는 사용자
    fun findUserIdsToDetach(withdrawnBefore: OffsetDateTime): List<UserId>

    // before 전에 탈퇴한 계정의 연결에서 이메일·이름·사진·사용자 이름을 지우고(식별자는 남긴다) 지운 행 수를 돌려준다
    fun eraseWithdrawnBefore(before: OffsetDateTime): Int

    // 계정을 둔 채 before 전에 끊은 연결을 지우고 그 수를 돌려준다. 탈퇴한 계정에서 떼어 낸 연결(탈퇴한 뒤에 끊은 것)은 계정과 함께 2년 둔다
    fun deleteUnlinkedBefore(before: OffsetDateTime): Int
}
