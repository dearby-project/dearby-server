package io.wid.dearby.domain.report

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import java.time.OffsetDateTime
import java.util.UUID

// 신고(docs/api/report.md). user·profile과 따로 둔 도메인이다. 무엇을 신고했는지는 신고 도메인과 그 대상의 id(targetId)로 가리키고,
// 대상이 지워지거나 바뀌어도 알아보게 신고 시점의 표시 이름(targetDisplayName, 프로필은 핸들)을 남긴다.
// 신고한 사람·처리한 관리자의 사용자 행이 지워지면 그 id는 null이다.
// 2026-11-09 사용자 결정(#35): 규칙은 이 객체에 둔다. 만들 때의 규칙은 init에서 봐서 copy로도 피하지 못한다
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
) {
    init {
        // 2026-11-09 사용자 결정(#31): 기타 사유는 무엇인지 알 수 있게 내용을 꼭 받는다
        if (reason == ReportReason.OTHER && detail.isNullOrBlank()) throw InvalidInputException("기타 사유는 신고 내용을 넣어 주세요")
    }
}
