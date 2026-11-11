package io.wid.dearby.application.phoneverification.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.phoneverification.PhoneVerification
import java.time.OffsetDateTime

// 휴대폰 인증 기록(phone_verifications) 저장소(#164). 구현은 adaptor/persistence
interface PhoneVerificationRepository {

    // 인증 기록 쓰기를 한 줄로 세운다(트랜잭션 잠금, 커밋·롤백하면 풀린다). 다시 쓰기·횟수를 본 뒤 넣기까지 다른 요청이 끼지 못한다
    fun lockVerifying()

    fun existsByTokenHash(tokenHash: String): Boolean

    // 그 사용자가 since 뒤에 남긴 기록 시각(오래된 순)
    fun verificationTimesByUserSince(userId: UserId, since: OffsetDateTime): List<OffsetDateTime>

    fun create(phoneVerification: PhoneVerification)

    // before 전에 만든 기록을 지우고 지운 수를 돌려준다
    fun deleteCreatedBefore(before: OffsetDateTime): Int
}
