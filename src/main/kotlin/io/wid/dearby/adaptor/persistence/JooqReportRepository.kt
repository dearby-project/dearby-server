package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ReportsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.REPORTS
import io.wid.dearby.application.report.required.ReportRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.report.Report
import io.wid.dearby.domain.report.ReportDomain
import io.wid.dearby.domain.report.ReportId
import io.wid.dearby.domain.report.ReportReason
import io.wid.dearby.domain.report.ReportStatus
import org.jooq.Condition
import org.jooq.DSLContext
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 신고(reports). 유일 키(처리 전 신고)·외래 키(신고한 사람·처리한 관리자) 위반은 제약 이름으로 가려 도메인 오류로 바꾼다.
// 사용자 외래 키 위반은 그 계정이 막 지워진 것이다(access token은 1분 동안 남는다). 대상(target_id)에는 외래 키가 없다
@Repository
class JooqReportRepository(private val dslContext: DSLContext) : ReportRepository {

    // 유일 키 위반(DuplicateKeyException)도 DataIntegrityViolationException의 하위 타입이라 함께 잡는다
    override fun create(report: Report): Report = try {
        dslContext.insertInto(REPORTS)
            .set(REPORTS.ID, report.id)
            .set(REPORTS.REPORT_DOMAIN, report.reportDomain.name)
            .set(REPORTS.TARGET_ID, report.targetId)
            .set(REPORTS.TARGET_DISPLAY_NAME, report.targetDisplayName)
            .set(REPORTS.REPORTER_ID, report.reporterId)
            .set(REPORTS.REASON, report.reason.name)
            .set(REPORTS.DETAIL, report.detail)
            .set(REPORTS.STATUS, report.status.name)
            .set(REPORTS.CREATED_AT, report.createdAt)
            .set(REPORTS.TARGET_CONTENT, report.targetContent)
            .returning()
            .fetchSingle()
            .toReport()
    } catch (e: DataIntegrityViolationException) {
        throw when (constraintOf(e)) {
            PENDING_KEY -> ConflictException(
                "이미 신고했습니다. 처리될 때까지 기다려 주세요",
                "Pending report exists: ${report.reporterId} -> ${report.reportDomain} ${report.targetId}",
                "REPORT_ALREADY_PENDING",
            )

            REPORTER_FOREIGN_KEY -> accountNotFound(report.reporterId, e)

            else -> e
        }
    }

    // 접수 시각이 같으면 id 순이라 쪽을 넘겨도 순서가 흔들리지 않는다
    override fun findPage(reportDomain: ReportDomain, status: ReportStatus?, offset: Long, limit: Int): List<Report> =
        dslContext.selectFrom(REPORTS)
            .where(inDomain(reportDomain, status))
            .orderBy(REPORTS.CREATED_AT.desc(), REPORTS.ID.desc())
            .limit(limit)
            .offset(offset)
            .fetch { it.toReport() }

    override fun count(reportDomain: ReportDomain, status: ReportStatus?): Int =
        dslContext.fetchCount(REPORTS, inDomain(reportDomain, status))

    // 잠근 행은 이 트랜잭션이 끝날 때까지 다른 트랜잭션이 잠그거나 고치지 못한다. 기다리던 쪽은 앞 트랜잭션이 커밋한 뒤의 행을 받는다
    override fun findForUpdate(reportDomain: ReportDomain, id: ReportId): Report? = dslContext.selectFrom(REPORTS)
        .where(inDomain(reportDomain), REPORTS.ID.eq(id))
        .forUpdate()
        .fetchOne()
        ?.toReport()

    // 처리 상태와 처리한 관리자·시각만 쓴다(나머지 칸은 접수할 때 그대로다)
    override fun updateReview(report: Report): Report = try {
        dslContext.update(REPORTS)
            .set(REPORTS.STATUS, report.status.name)
            .set(REPORTS.REVIEWER_ID, report.reviewerId)
            .set(REPORTS.REVIEWED_AT, report.reviewedAt)
            .where(REPORTS.ID.eq(report.id))
            .returning()
            .fetchSingle()
            .toReport()
    } catch (e: DataIntegrityViolationException) {
        if (constraintOf(e) != REVIEWER_FOREIGN_KEY) throw e
        throw accountNotFound(report.reviewerId, e)
    }

    // 그 도메인의 신고(status가 있으면 그 상태만)
    private fun inDomain(reportDomain: ReportDomain, status: ReportStatus? = null): Condition {
        val condition = REPORTS.REPORT_DOMAIN.eq(reportDomain.name)
        return if (status == null) condition else condition.and(REPORTS.STATUS.eq(status.name))
    }

    override fun deleteCreatedBefore(before: OffsetDateTime): Int =
        dslContext.deleteFrom(REPORTS).where(REPORTS.CREATED_AT.lt(before)).execute()

    private fun accountNotFound(userId: UserId?, e: DataIntegrityViolationException) =
        AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: $userId", e)

    private fun constraintOf(e: DataIntegrityViolationException): String? = generateSequence<Throwable>(e) { it.cause }
        .filterIsInstance<PSQLException>().firstOrNull()?.serverErrorMessage?.constraint

    private fun ReportsRecord.toReport() = Report(
        id = id!!,
        reportDomain = ReportDomain.valueOf(reportDomain!!),
        targetId = targetId!!,
        targetDisplayName = targetDisplayName!!,
        reporterId = reporterId,
        reason = ReportReason.valueOf(reason!!),
        detail = detail,
        status = ReportStatus.valueOf(status!!),
        createdAt = createdAt!!,
        reviewerId = reviewerId,
        reviewedAt = reviewedAt,
        targetContent = targetContent,
    )

    private companion object {
        const val PENDING_KEY = "reports_pending_key" // V6에서 지은 부분 유일 인덱스 이름
        const val REPORTER_FOREIGN_KEY = "reports_reporter_id_fkey" // 외래 키는 PostgreSQL 기본 이름
        const val REVIEWER_FOREIGN_KEY = "reports_reviewer_id_fkey"
    }
}
