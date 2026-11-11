package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.PHONE_VERIFICATIONS
import io.wid.dearby.application.phoneverification.required.PhoneVerificationRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.phoneverification.PhoneVerification
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 휴대폰 인증 기록(phone_verifications, #164). 토큰은 해시만 있다
@Repository
class JooqPhoneVerificationRepository(private val dslContext: DSLContext) : PhoneVerificationRepository {

    // 트랜잭션 잠금이라 커밋·롤백하면 풀린다. 서버가 여럿이어도 DB 하나에서 차례를 세운다
    override fun lockVerifying() {
        dslContext.execute("select pg_advisory_xact_lock({0})", VERIFYING_LOCK_KEY)
    }

    override fun existsByTokenHash(tokenHash: String): Boolean =
        dslContext.fetchExists(PHONE_VERIFICATIONS, PHONE_VERIFICATIONS.TOKEN_HASH.eq(tokenHash))

    override fun verificationTimesByUserSince(userId: UserId, since: OffsetDateTime): List<OffsetDateTime> =
        dslContext.select(PHONE_VERIFICATIONS.CREATED_AT).from(PHONE_VERIFICATIONS)
            .where(PHONE_VERIFICATIONS.USER_ID.eq(userId), PHONE_VERIFICATIONS.CREATED_AT.gt(since))
            .orderBy(PHONE_VERIFICATIONS.CREATED_AT)
            .fetch { it.value1()!! }

    override fun create(phoneVerification: PhoneVerification) {
        dslContext.insertInto(PHONE_VERIFICATIONS)
            .set(PHONE_VERIFICATIONS.ID, phoneVerification.id)
            .set(PHONE_VERIFICATIONS.USER_ID, phoneVerification.userId)
            .set(PHONE_VERIFICATIONS.TOKEN_HASH, phoneVerification.tokenHash)
            .set(PHONE_VERIFICATIONS.CREATED_AT, phoneVerification.createdAt)
            .execute()
    }

    override fun deleteCreatedBefore(before: OffsetDateTime): Int =
        dslContext.deleteFrom(PHONE_VERIFICATIONS).where(PHONE_VERIFICATIONS.CREATED_AT.lt(before)).execute()

    private companion object {
        // 인증 기록 쓰기의 잠금 번호(다른 잠금과 겹치지 않으면 된다. 이메일 인증 요청은 163_001)
        const val VERIFYING_LOCK_KEY = 164_001L
    }
}
