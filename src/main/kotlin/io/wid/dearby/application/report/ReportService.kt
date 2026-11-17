package io.wid.dearby.application.report

import io.wid.dearby.application.report.required.ReportRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.report.Report
import io.wid.dearby.domain.report.ReportDomain
import io.wid.dearby.domain.report.ReportId
import io.wid.dearby.domain.report.ReportStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 신고(docs/api/report.md): 로그인한 사용자의 신고 접수, 관리자의 목록과 처리 표시(처리함·기각). 모두 신고 도메인 하나 안에서 한다.
// 2026-11-09 사용자 결정("사칭 핸들은 어쩔 수 없어. 단 신고할 수 있게 하자", 주소는 /v1/reports/{도메인}): 신고는 user·profile과 따로 둔 도메인이다.
// 대상은 도메인마다 ReportTargetResolver가 찾고(프로필은 ProfileService, 한 방향) user·profile은 report를 모른다.
// 처리 표시는 기록일 뿐이고 프로필 숨기기·핸들 회수 같은 조치와 알림은 다음 단계다
@Service
class ReportService(
    private val reportRepository: ReportRepository,
    private val reportTargetResolvers: ReportTargetResolvers,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 신고한다. 대상은 그 도메인의 ReportTargetResolver가 본문의 식별자로 찾고, 신고에는 대상 id와 신고 시점의 표시 이름을 남긴다.
     * @throws InvalidInputException 대상 식별자가 없거나 신고 내용이 규칙에 맞지 않을 때(기타 사유인데 내용이 없을 때 포함, 이것은 Report가 본다),
     * 자기 자신(의 것)을 신고할 때
     * @throws NotFoundException 대상이 없을 때(프로필은 PROFILE_NOT_FOUND)
     * @throws ConflictException 같은 대상에 대한 내 신고가 아직 처리 전일 때(REPORT_ALREADY_PENDING)
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(
        InvalidInputException::class,
        NotFoundException::class,
        ConflictException::class,
        AuthenticationFailedException::class,
    )
    @Transactional
    fun report(reporterId: UserId, reportDomain: ReportDomain, reportDraft: ReportDraft): Report {
        val detail = normalizedDetail(reportDraft.detail)
        val target = reportTargetResolvers[reportDomain].resolve(reportDraft.copy(reporterId = reporterId))
        if (target.ownerId == reporterId) {
            throw InvalidInputException("자기 자신은 신고할 수 없습니다", "Self report: $reporterId")
        }
        val report = Report(
            id = UUID.randomUUID(),
            reportDomain = reportDomain,
            targetId = target.id,
            targetDisplayName = target.displayName,
            reporterId = reporterId,
            reason = reportDraft.reason,
            detail = detail,
            status = ReportStatus.PENDING,
            createdAt = now(),
            reviewerId = null,
            reviewedAt = null,
            targetContent = target.content,
        )
        return reportRepository.create(report)
    }

    /**
     * 그 도메인에서 처리 상태로 거른(null이면 모두) 최신순 목록의 한 쪽(page는 0부터)과 같은 조건의 전체 신고 수.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true)
    fun list(reportDomain: ReportDomain, status: ReportStatus?, page: Int, size: Int): ReportPage {
        if (page < 0) throw InvalidInputException("요청 값이 올바르지 않습니다: page")
        if (size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        val reports = reportRepository.findPage(reportDomain, status, page.toLong() * size, size)
        return ReportPage(reports, reportRepository.count(reportDomain, status))
    }

    /**
     * 그 도메인의 신고를 처리함(RESOLVED)이나 기각(DISMISSED)으로 표시한다. 규칙은 Report.review가 정한다(#31: 처리한 신고도 다른 상태로
     * 고칠 수 있고 그때 처리한 관리자·시각이 바뀐다. 이미 그 상태면 바꾸지 않는다). 행을 잠가 불러오므로 두 관리자가 동시에 고치면
     * 차례로 보낸 것과 같다: 같은 상태면 먼저 처리한 기록이 남고, 다른 상태면 나중에 적용된 쪽이 남는다.
     * @throws NotFoundException 그 도메인에 없는 신고일 때
     * @throws InvalidInputException 처리 상태로 PENDING을 보냈을 때
     * @throws AuthenticationFailedException 다른 상태로 바꾸는데 관리자 계정이 지워졌을 때
     */
    @Throws(NotFoundException::class, InvalidInputException::class, AuthenticationFailedException::class)
    @Transactional
    fun review(reportDomain: ReportDomain, reportId: ReportId, reviewerId: UserId, status: ReportStatus): Report {
        val report = reportRepository.findForUpdate(reportDomain, reportId) ?: throw notFound(reportId)
        val reviewed = report.review(status, reviewerId, now())
        // 이미 그 상태라 바뀐 것이 없으면 쓰지 않는다
        return if (reviewed == report) report else reportRepository.updateReview(reviewed)
    }

    // 앞뒤 공백을 지우고 비면 null. 글자 수는 유니코드 문자(code point) 단위로 DB varchar와 같다.
    // 줄바꿈·탭 밖의 제어 문자는 받지 않는다(NUL은 PostgreSQL이 저장하지 못해 500이 된다)
    private fun normalizedDetail(detail: String?): String? {
        val text = detail?.trim()?.ifEmpty { null } ?: return null
        if (text.codePointCount(0, text.length) > DETAIL_MAX_LENGTH) {
            throw InvalidInputException("신고 내용은 ${DETAIL_MAX_LENGTH}자까지 쓸 수 있습니다")
        }
        if (text.any { it.isISOControl() && it !in "\t\n\r" }) {
            throw InvalidInputException("신고 내용에 쓸 수 없는 문자가 있습니다")
        }
        return text
    }

    // 하루 한 번 파기(#22): 만든 지 2년 지난 신고. 신고한 사람·대상이 탈퇴해도 그때까지 남는다
    @Transactional
    fun destroyExpired(at: OffsetDateTime) {
        log.info("Retention reports: deleted {} reports", reportRepository.deleteCreatedBefore(at - Retention.RECORD))
    }

    private fun notFound(reportId: ReportId) = NotFoundException("신고를 찾을 수 없습니다", "Report not found: $reportId")

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private companion object {
        const val DETAIL_MAX_LENGTH = 500 // reports.detail
        const val MAX_PAGE_SIZE = 100
    }
}
