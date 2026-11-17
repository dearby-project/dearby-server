package io.wid.dearby.adaptor.web.v1.reports

import io.wid.dearby.application.report.ReportDraft
import io.wid.dearby.application.report.ReportPage
import io.wid.dearby.application.report.ReportService
import io.wid.dearby.domain.report.Report
import io.wid.dearby.domain.report.ReportDomain
import io.wid.dearby.domain.report.ReportReason
import io.wid.dearby.domain.report.ReportStatus
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.UUID

// 신고(docs/api/report.md). 2026-11-09 사용자 결정: 주소는 /v1/reports/{도메인}이고 도메인은 복수형 자원 이름(profiles)이다.
// 모르는 도메인은 인가보다 먼저 400이다(ReportDomainConverter). 만들기는 로그인 사용자(USER), 목록·처리 표시는 관리자(ADMIN)만 한다.
// 관리자 역할은 DB에서 직접 준다(user_roles). UUID가 아닌 reportId, 모르는 status도 400(ApiExceptionHandler)
@RestController
@RequestMapping("/v1/reports")
class ReportController(private val reportService: ReportService) {

    // 201과 신고 id·접수 시각. 대상 식별자가 없거나, 기타 사유인데 내용이 없거나, 자기 자신이면 400,
    // 없는 대상 404(프로필은 PROFILE_NOT_FOUND), 같은 대상에 대한 내 신고가 처리 전이면 409 REPORT_ALREADY_PENDING
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/{domain}")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@PathVariable("domain") reportDomain: ReportDomain, @RequestBody request: ReportRequest, user: User) =
        ReportReceiptResponse.from(reportService.report(user.id, reportDomain, request.toDraft()))

    // 그 도메인의 최신순 목록. status로 거르고(빼면 모두) page는 0부터, size는 1~100(기본 20). 범위 밖이면 400
    @RolesAllowed(UserRole.Name.ADMIN)
    @GetMapping("/{domain}")
    fun list(
        @PathVariable("domain") reportDomain: ReportDomain,
        @RequestParam("status", required = false) status: ReportStatus?,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
    ) = ReportListResponse.from(reportService.list(reportDomain, status, page, size))

    // 신고를 RESOLVED(처리함)나 DISMISSED(기각)로 표시하고 200과 그 신고를 준다. 처리한 관리자는 토큰의 사용자다.
    // 처리한 신고도 다른 상태로 고칠 수 있고 이미 그 상태면 바꾸지 않고 200이다. PENDING을 보내면 400, 그 도메인에 없는 신고 404
    @RolesAllowed(UserRole.Name.ADMIN)
    @PatchMapping("/{domain}/{reportId}")
    fun review(
        @PathVariable("domain") reportDomain: ReportDomain,
        @PathVariable("reportId") reportId: UUID,
        @RequestBody request: ReportStatusRequest,
        user: User,
    ) = ReportResponse.from(reportService.review(reportDomain, reportId, user.id, request.status))
}

// 만들기 본문. 대상 식별자는 도메인마다 다르다: profiles는 handle, team-invitations는 invitationId.
// reason은 꼭 넣는다(빠졌거나 모르는 값이면 읽을 수 없는 본문 400)
data class ReportRequest(
    val handle: String? = null,
    val reason: ReportReason,
    val detail: String? = null,
    val invitationId: UUID? = null,
) {
    fun toDraft() = ReportDraft(handle, reason, detail, invitationId)
}

data class ReportStatusRequest(val status: ReportStatus)

// createdAt은 접수 시각
data class ReportReceiptResponse(val id: UUID, val createdAt: OffsetDateTime) {
    companion object {
        fun from(report: Report) = ReportReceiptResponse(report.id, report.createdAt)
    }
}

// 목록·처리 표시의 신고 하나. 도메인은 주소에 있어 싣지 않는다. targetDisplayName은 신고 시점의 이름(프로필은 핸들)이라 지금과 다를 수 있다.
// reporterId·reviewerId는 그 사용자 행이 지워지면 null이고, reviewerId·reviewedAt은 처리 전이면 null
data class ReportResponse(
    val id: UUID,
    val targetId: UUID,
    val targetDisplayName: String,
    val reporterId: UUID?,
    val reason: ReportReason,
    val detail: String?,
    val status: ReportStatus,
    val createdAt: OffsetDateTime,
    val reviewerId: UUID?,
    val reviewedAt: OffsetDateTime?,
    val targetContent: String?, // 신고 시점의 신고한 글(팀 초대의 메시지). 프로필 신고는 null
) {
    companion object {
        fun from(report: Report) = ReportResponse(
            id = report.id,
            targetId = report.targetId,
            targetDisplayName = report.targetDisplayName,
            reporterId = report.reporterId,
            reason = report.reason,
            detail = report.detail,
            status = report.status,
            createdAt = report.createdAt,
            reviewerId = report.reviewerId,
            reviewedAt = report.reviewedAt,
            targetContent = report.targetContent,
        )
    }
}

// totalCount는 그 도메인에서 같은 조건(status)의 전체 신고 수(쪽과 무관)
data class ReportListResponse(val items: List<ReportResponse>, val totalCount: Int) {
    companion object {
        fun from(reportPage: ReportPage) =
            ReportListResponse(reportPage.reports.map(ReportResponse::from), reportPage.totalCount)
    }
}
