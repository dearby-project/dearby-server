package io.wid.dearby.application.emailverification.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.emailverification.EmailVerification
import java.time.OffsetDateTime

// 이메일 인증 요청(email_verifications) 저장소(#163). 구현은 adaptor/persistence
interface EmailVerificationRepository {

    // 인증 요청 받기를 한 줄로 세운다(트랜잭션 잠금, 커밋·롤백하면 풀린다). 횟수를 센 뒤 넣기까지 다른 요청이 끼지 못한다
    fun lockRequesting()

    // 그 사용자가 since 뒤에 만든 요청 시각(오래된 순). 무효·사용한 요청도 센다
    fun requestTimesByUserSince(userId: UserId, since: OffsetDateTime): List<OffsetDateTime>

    // 그 주소 키(EmailVerification.rateKey)로 since 뒤에 만든 요청 시각(오래된 순). 사용자를 가리지 않는다
    fun requestTimesByEmailKeySince(emailKey: String, since: OffsetDateTime): List<OffsetDateTime>

    // 그 사용자의 쓰지 않았고 무효가 아닌 요청에 무효 시각을 찍는다(끝난 요청 포함)
    fun invalidateOpen(userId: UserId, at: OffsetDateTime)

    fun create(emailVerification: EmailVerification)

    // 그 사용자의 쓰지 않았고 무효가 아닌 가장 최근 요청을 잠그고(select for update) 읽는다. 끝났는지는 보지 않는다
    fun findLatestOpenForUpdate(userId: UserId): EmailVerification?

    // 링크 토큰 해시로 요청을 잠그고 읽는다
    fun findByTokenHashForUpdate(tokenHash: String): EmailVerification?

    // 틀린 횟수·사용 시각·무효 시각을 쓴다
    fun update(emailVerification: EmailVerification)

    // before 전에 만든 요청을 지우고 지운 수를 돌려준다
    fun deleteCreatedBefore(before: OffsetDateTime): Int
}
