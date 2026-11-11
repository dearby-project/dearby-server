package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.CONTACT_VERIFICATIONS
import io.wid.dearby.application.contactverification.required.ContactVerificationRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.contactverification.ContactVerification
import io.wid.dearby.domain.profile.ContactType
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 연락처 인증 기록(contact_verifications, #163·#164). 토큰은 해시만 있다
@Repository
class JooqContactVerificationRepository(private val dslContext: DSLContext) : ContactVerificationRepository {

    // 트랜잭션 잠금이라 커밋·롤백하면 풀린다. 서버가 여럿이어도 DB 하나에서 차례를 세운다
    override fun lockVerifying() {
        dslContext.execute("select pg_advisory_xact_lock({0})", VERIFYING_LOCK_KEY)
    }

    override fun existsByTokenHash(tokenHash: String): Boolean =
        dslContext.fetchExists(CONTACT_VERIFICATIONS, CONTACT_VERIFICATIONS.TOKEN_HASH.eq(tokenHash))

    override fun verificationTimesSince(
        userId: UserId,
        type: ContactType,
        since: OffsetDateTime,
    ): List<OffsetDateTime> = dslContext.select(CONTACT_VERIFICATIONS.CREATED_AT).from(CONTACT_VERIFICATIONS)
        .where(
            CONTACT_VERIFICATIONS.USER_ID.eq(userId),
            CONTACT_VERIFICATIONS.TYPE.eq(type.name),
            CONTACT_VERIFICATIONS.CREATED_AT.gt(since),
        )
        .orderBy(CONTACT_VERIFICATIONS.CREATED_AT)
        .fetch { it.value1()!! }

    override fun create(contactVerification: ContactVerification) {
        dslContext.insertInto(CONTACT_VERIFICATIONS)
            .set(CONTACT_VERIFICATIONS.ID, contactVerification.id)
            .set(CONTACT_VERIFICATIONS.USER_ID, contactVerification.userId)
            .set(CONTACT_VERIFICATIONS.TYPE, contactVerification.type.name)
            .set(CONTACT_VERIFICATIONS.TOKEN_HASH, contactVerification.tokenHash)
            .set(CONTACT_VERIFICATIONS.CREATED_AT, contactVerification.createdAt)
            .execute()
    }

    override fun deleteCreatedBefore(before: OffsetDateTime): Int =
        dslContext.deleteFrom(CONTACT_VERIFICATIONS).where(CONTACT_VERIFICATIONS.CREATED_AT.lt(before)).execute()

    private companion object {
        // 인증 기록 쓰기의 잠금 번호(다른 잠금과 겹치지 않으면 된다)
        const val VERIFYING_LOCK_KEY = 164_001L
    }
}
