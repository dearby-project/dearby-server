package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.InquiriesRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.INQUIRIES
import io.wid.dearby.application.inquiry.required.InquiryRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.inquiry.Inquiry
import io.wid.dearby.domain.inquiry.InquiryId
import io.wid.dearby.domain.inquiry.InquiryStatus
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 문의(inquiries). 외래 키(보낸 사람·처리한 관리자) 위반은 제약 이름으로 가려 도메인 오류로 바꾼다.
// 사용자 외래 키 위반은 그 계정이 막 지워진 것이다(access token은 1분 동안 남는다)
@Repository
class JooqInquiryRepository(private val dslContext: DSLContext) : InquiryRepository {

    // 트랜잭션 잠금이라 커밋·롤백하면 풀린다. 서버가 여럿이어도 DB 하나에서 차례를 세운다
    override fun lockReceiving() {
        dslContext.execute("select pg_advisory_xact_lock({0})", RECEIVING_LOCK_KEY)
    }

    override fun countBySenderSince(senderId: UserId?, since: OffsetDateTime): Int = dslContext.fetchCount(
        INQUIRIES,
        INQUIRIES.CREATED_AT.gt(since),
        if (senderId == null) INQUIRIES.SENDER_ID.isNull else INQUIRIES.SENDER_ID.eq(senderId),
    )

    override fun create(inquiry: Inquiry): Inquiry = try {
        dslContext.insertInto(INQUIRIES)
            .set(INQUIRIES.ID, inquiry.id)
            .set(INQUIRIES.SENDER_ID, inquiry.senderId)
            .set(INQUIRIES.EMAIL, inquiry.email)
            .set(INQUIRIES.CONTENT, inquiry.content)
            .set(INQUIRIES.STATUS, inquiry.status.name)
            .set(INQUIRIES.CREATED_AT, inquiry.createdAt)
            .returning()
            .fetchSingle()
            .toInquiry()
    } catch (e: DataIntegrityViolationException) {
        if (constraintOf(e) != SENDER_FOREIGN_KEY) throw e
        throw accountNotFound(inquiry.senderId, e)
    }

    // 잠근 행은 이 트랜잭션이 끝날 때까지 다른 트랜잭션이 잠그거나 고치지 못한다
    override fun findForUpdate(id: InquiryId): Inquiry? = dslContext.selectFrom(INQUIRIES)
        .where(INQUIRIES.ID.eq(id))
        .forUpdate()
        .fetchOne()
        ?.toInquiry()

    // 받은 시각이 같으면 id 순이라 쪽을 넘겨도 순서가 흔들리지 않는다
    override fun findPage(status: InquiryStatus?, offset: Long, limit: Int): List<Inquiry> =
        dslContext.selectFrom(INQUIRIES)
            .where(withStatus(status))
            .orderBy(INQUIRIES.CREATED_AT.desc(), INQUIRIES.ID.desc())
            .limit(limit)
            .offset(offset)
            .fetch { it.toInquiry() }

    override fun count(status: InquiryStatus?): Int = dslContext.fetchCount(INQUIRIES, withStatus(status))

    // 처리 상태와 처리한 관리자·시각만 쓴다(나머지 칸은 받을 때 그대로다)
    override fun updateReview(inquiry: Inquiry): Inquiry = try {
        dslContext.update(INQUIRIES)
            .set(INQUIRIES.STATUS, inquiry.status.name)
            .set(INQUIRIES.REVIEWER_ID, inquiry.reviewerId)
            .set(INQUIRIES.REVIEWED_AT, inquiry.reviewedAt)
            .where(INQUIRIES.ID.eq(inquiry.id))
            .returning()
            .fetchSingle()
            .toInquiry()
    } catch (e: DataIntegrityViolationException) {
        if (constraintOf(e) != REVIEWER_FOREIGN_KEY) throw e
        throw accountNotFound(inquiry.reviewerId, e)
    }

    // reviewed_at이 null인 처리 전 문의는 비교가 참이 되지 않아 남는다
    override fun deleteReviewedBefore(before: OffsetDateTime): Int =
        dslContext.deleteFrom(INQUIRIES).where(INQUIRIES.REVIEWED_AT.lt(before)).execute()

    override fun deletePendingCreatedBefore(before: OffsetDateTime): Int = dslContext.deleteFrom(INQUIRIES)
        .where(INQUIRIES.STATUS.eq(InquiryStatus.PENDING.name), INQUIRIES.CREATED_AT.lt(before))
        .execute()

    private fun withStatus(status: InquiryStatus?): Condition =
        if (status == null) DSL.noCondition() else INQUIRIES.STATUS.eq(status.name)

    private fun accountNotFound(userId: UserId?, e: DataIntegrityViolationException) =
        AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: $userId", e)

    private fun constraintOf(e: DataIntegrityViolationException): String? = generateSequence<Throwable>(e) { it.cause }
        .filterIsInstance<PSQLException>().firstOrNull()?.serverErrorMessage?.constraint

    private fun InquiriesRecord.toInquiry() = Inquiry(
        id = id!!,
        senderId = senderId,
        email = email!!,
        content = content!!,
        status = InquiryStatus.valueOf(status!!),
        createdAt = createdAt!!,
        reviewerId = reviewerId,
        reviewedAt = reviewedAt,
    )

    private companion object {
        // 문의 받기의 잠금 번호(아무 숫자나 다른 잠금과 겹치지 않으면 된다. RetentionScheduler는 220_001)
        const val RECEIVING_LOCK_KEY = 700_001L
        const val SENDER_FOREIGN_KEY = "inquiries_sender_id_fkey" // V18에서 지은 이름
        const val REVIEWER_FOREIGN_KEY = "inquiries_reviewer_id_fkey"
    }
}
