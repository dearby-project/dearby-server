package io.wid.dearby.domain.report

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import java.time.OffsetDateTime
import java.util.UUID

// 신고(docs/api/report.md). user·profile과 따로 둔 도메인이다. 무엇을 신고했는지는 신고 도메인과 그 대상의 id(targetId)로 가리키고,
// 대상이 지워지거나 바뀌어도 알아보게 신고 시점의 표시 이름(targetDisplayName, 프로필은 핸들)을 남긴다.
// 신고한 사람·처리한 관리자의 사용자 행이 지워지면 그 id는 null이다.
// 2026-11-09 사용자 결정(#35): 규칙은 이 객체에 둔다. 상태를 바꾸는 일(처리 표시)은 메서드가 새 객체를 돌려주고(시각은 application이 넘긴다),
// 만들 때의 규칙은 init에서 봐서 copy로도 피하지 못한다
data class Report(
    val id: ReportId,
    val reportDomain: ReportDomain,
    val targetId: UUID,
    val targetDisplayName: String,
    val reporterId: UserId?,
    val reason: ReportReason,
    val detail: String?,
    val status: ReportStatus,
    val createdAt: OffsetDateTime,
    val reviewerId: UserId?, // 처리(처리함·기각)한 관리자. 처리 전이면 null
    val reviewedAt: OffsetDateTime?,
    val targetContent: String? = null, // 신고 시점에 신고한 글(팀 초대는 그 메시지). 프로필 신고는 null
) {
    init {
        // 2026-11-09 사용자 결정(#31): 기타 사유는 무엇인지 알 수 있게 내용을 꼭 받는다
        if (reason == ReportReason.OTHER && detail.isNullOrBlank()) throw InvalidInputException("기타 사유는 신고 내용을 넣어 주세요")
        // 처리 전이면 처리한 관리자·시각이 없고, 처리했으면 시각이 있다(처리한 관리자는 그 사용자 행이 지워지면 null). reports의 check와 같다
        check(if (status == ReportStatus.PENDING) reviewerId == null && reviewedAt == null else reviewedAt != null) {
            "Report $id: review fields do not match status $status"
        }
    }

    /**
     * 처리함(RESOLVED)이나 기각(DISMISSED)으로 표시한 신고. 2026-11-09 사용자 결정(#31): 이미 그 상태면 이 신고를 그대로 돌려주고
     * (처리한 관리자·시각 그대로), 다른 상태면 처리한 관리자와 시각을 바꾼 새 신고를 돌려준다. 처리 전(PENDING)으로는 되돌리지 않는다.
     * @throws InvalidInputException 처리 상태로 PENDING을 보냈을 때
     */
    @Throws(InvalidInputException::class)
    fun review(status: ReportStatus, reviewerId: UserId, at: OffsetDateTime): Report {
        if (status == ReportStatus.PENDING) throw InvalidInputException("처리 상태는 RESOLVED나 DISMISSED로만 바꿀 수 있습니다")
        return if (status == this.status) this else copy(status = status, reviewerId = reviewerId, reviewedAt = at)
    }
}
