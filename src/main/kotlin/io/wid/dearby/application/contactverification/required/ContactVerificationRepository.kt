package io.wid.dearby.application.contactverification.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.contactverification.ContactVerification
import io.wid.dearby.domain.profile.ContactType
import java.time.OffsetDateTime

// 연락처 인증 기록(contact_verifications) 저장소(#163·#164). 구현은 adaptor/persistence
interface ContactVerificationRepository {

    // 인증 기록 쓰기를 한 줄로 세운다(트랜잭션 잠금, 커밋·롤백하면 풀린다). 다시 쓰기·횟수를 본 뒤 넣기까지 다른 요청이 끼지 못한다
    fun lockVerifying()

    fun existsByTokenHash(tokenHash: String): Boolean

    // 그 사용자가 since 뒤에 남긴 그 종류의 기록 시각(오래된 순)
    fun verificationTimesSince(userId: UserId, type: ContactType, since: OffsetDateTime): List<OffsetDateTime>

    fun create(contactVerification: ContactVerification)

    // before 전에 만든 기록을 지우고 지운 수를 돌려준다
    fun deleteCreatedBefore(before: OffsetDateTime): Int
}
