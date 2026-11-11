package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.EmailVerificationsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.EMAIL_VERIFICATIONS
import io.wid.dearby.application.emailverification.required.EmailVerificationRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.emailverification.EmailVerification
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 이메일 인증 요청(email_verifications, #163). 코드·토큰은 해시만 있다. 주소 횟수는 email_key 인덱스로 센다
@Repository
class JooqEmailVerificationRepository(private val dslContext: DSLContext) : EmailVerificationRepository {

    // 트랜잭션 잠금이라 커밋·롤백하면 풀린다. 서버가 여럿이어도 DB 하나에서 차례를 세운다
    override fun lockRequesting() {
        dslContext.execute("select pg_advisory_xact_lock({0})", REQUESTING_LOCK_KEY)
    }

    override fun requestTimesByUserSince(userId: UserId, since: OffsetDateTime): List<OffsetDateTime> =
        dslContext.select(EMAIL_VERIFICATIONS.CREATED_AT).from(EMAIL_VERIFICATIONS)
            .where(EMAIL_VERIFICATIONS.USER_ID.eq(userId), EMAIL_VERIFICATIONS.CREATED_AT.gt(since))
            .orderBy(EMAIL_VERIFICATIONS.CREATED_AT)
            .fetch { it.value1()!! }

    override fun requestTimesByEmailKeySince(emailKey: String, since: OffsetDateTime): List<OffsetDateTime> =
        dslContext.select(EMAIL_VERIFICATIONS.CREATED_AT).from(EMAIL_VERIFICATIONS)
            .where(EMAIL_VERIFICATIONS.EMAIL_KEY.eq(emailKey), EMAIL_VERIFICATIONS.CREATED_AT.gt(since))
            .orderBy(EMAIL_VERIFICATIONS.CREATED_AT)
            .fetch { it.value1()!! }

    override fun invalidateOpen(userId: UserId, at: OffsetDateTime) {
        dslContext.update(EMAIL_VERIFICATIONS)
            .set(EMAIL_VERIFICATIONS.INVALIDATED_AT, at)
            .where(
                EMAIL_VERIFICATIONS.USER_ID.eq(userId),
                EMAIL_VERIFICATIONS.USED_AT.isNull,
                EMAIL_VERIFICATIONS.INVALIDATED_AT.isNull,
            )
            .execute()
    }

    override fun create(emailVerification: EmailVerification) {
        dslContext.insertInto(EMAIL_VERIFICATIONS)
            .set(EMAIL_VERIFICATIONS.ID, emailVerification.id)
            .set(EMAIL_VERIFICATIONS.USER_ID, emailVerification.userId)
            .set(EMAIL_VERIFICATIONS.EMAIL, emailVerification.email)
            .set(EMAIL_VERIFICATIONS.EMAIL_KEY, emailVerification.emailKey)
            .set(EMAIL_VERIFICATIONS.CODE_HASH, emailVerification.codeHash)
            .set(EMAIL_VERIFICATIONS.TOKEN_HASH, emailVerification.tokenHash)
            .set(EMAIL_VERIFICATIONS.FAILED_ATTEMPTS, emailVerification.failedAttempts)
            .set(EMAIL_VERIFICATIONS.CREATED_AT, emailVerification.createdAt)
            .set(EMAIL_VERIFICATIONS.EXPIRES_AT, emailVerification.expiresAt)
            .execute()
    }

    override fun findLatestOpenForUpdate(userId: UserId): EmailVerification? =
        dslContext.selectFrom(EMAIL_VERIFICATIONS)
            .where(
                EMAIL_VERIFICATIONS.USER_ID.eq(userId),
                EMAIL_VERIFICATIONS.USED_AT.isNull,
                EMAIL_VERIFICATIONS.INVALIDATED_AT.isNull,
            )
            .orderBy(EMAIL_VERIFICATIONS.CREATED_AT.desc())
            .limit(1)
            .forUpdate()
            .fetchOne()
            ?.toEmailVerification()

    override fun findByTokenHashForUpdate(tokenHash: String): EmailVerification? =
        dslContext.selectFrom(EMAIL_VERIFICATIONS)
            .where(EMAIL_VERIFICATIONS.TOKEN_HASH.eq(tokenHash))
            .forUpdate()
            .fetchOne()
            ?.toEmailVerification()

    override fun update(emailVerification: EmailVerification) {
        dslContext.update(EMAIL_VERIFICATIONS)
            .set(EMAIL_VERIFICATIONS.FAILED_ATTEMPTS, emailVerification.failedAttempts)
            .set(EMAIL_VERIFICATIONS.USED_AT, emailVerification.usedAt)
            .set(EMAIL_VERIFICATIONS.INVALIDATED_AT, emailVerification.invalidatedAt)
            .where(EMAIL_VERIFICATIONS.ID.eq(emailVerification.id))
            .execute()
    }

    override fun deleteCreatedBefore(before: OffsetDateTime): Int =
        dslContext.deleteFrom(EMAIL_VERIFICATIONS).where(EMAIL_VERIFICATIONS.CREATED_AT.lt(before)).execute()

    private fun EmailVerificationsRecord.toEmailVerification() = EmailVerification(
        id = id!!,
        userId = userId!!,
        email = email!!,
        emailKey = emailKey!!,
        codeHash = codeHash!!,
        tokenHash = tokenHash!!,
        failedAttempts = failedAttempts!!,
        createdAt = createdAt!!,
        expiresAt = expiresAt!!,
        usedAt = usedAt,
        invalidatedAt = invalidatedAt,
    )

    private companion object {
        // 인증 요청 받기의 잠금 번호(다른 잠금과 겹치지 않으면 된다. RetentionScheduler는 220_001, 문의 받기는 700_001)
        const val REQUESTING_LOCK_KEY = 163_001L
    }
}
