package io.wid.dearby.domain.report

import io.wid.dearby.domain.UserId
import java.time.OffsetDateTime
import java.util.UUID

// 신고(docs/api/report.md). user·profile과 따로 둔 도메인이다. 무엇을 신고했는지는 신고 도메인과 그 대상의 id(targetId)로 가리키고,
// 대상이 지워지거나 바뀌어도 알아보게 신고 시점의 표시 이름(targetDisplayName, 프로필은 핸들)을 남긴다.
// 신고한 사람·처리한 관리자의 사용자 행이 지워지면 그 id는 null이다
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
)
