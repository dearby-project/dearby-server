package io.wid.dearby.application.report.required

import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.report.Report
import io.wid.dearby.domain.report.ReportDomain
import io.wid.dearby.domain.report.ReportId
import io.wid.dearby.domain.report.ReportStatus
import java.time.OffsetDateTime

// 신고 저장소(reports). 구현은 adaptor/persistence. 늘 신고 도메인과 함께 찾는다: 다른 도메인의 신고는 없는 것과 같다
interface ReportRepository {

    /**
     * 신고를 저장하고 저장한 행을 돌려준다(시각은 DB에 저장된 값이라 목록과 같다).
     * @throws ConflictException 같은 사람이 같은 대상을 신고한 처리 전 신고가 있을 때(REPORT_ALREADY_PENDING)
     * @throws AuthenticationFailedException 신고한 사람의 계정이 없을 때(토큰은 맞지만 계정이 지워졌다)
     */
    @Throws(ConflictException::class, AuthenticationFailedException::class)
    fun create(report: Report): Report

    fun find(reportDomain: ReportDomain, id: ReportId): Report?

    // 그 도메인에서 처리 상태로 거른(null이면 모두) 최신순 목록의 offset번째부터 limit개
    fun findPage(reportDomain: ReportDomain, status: ReportStatus?, offset: Long, limit: Int): List<Report>

    // 그 도메인에서 처리 상태로 거른(null이면 모두) 신고 수
    fun count(reportDomain: ReportDomain, status: ReportStatus?): Int

    /**
     * 그 도메인의 처리 전 신고의 상태를 바꾸고 처리한 관리자와 시각을 남긴다. 없거나 이미 처리한 신고면 null.
     * @throws AuthenticationFailedException 관리자 계정이 없을 때(토큰은 맞지만 계정이 지워졌다)
     */
    @Throws(AuthenticationFailedException::class)
    fun review(
        reportDomain: ReportDomain,
        id: ReportId,
        status: ReportStatus,
        reviewerId: UserId,
        reviewedAt: OffsetDateTime,
    ): Report?
}
