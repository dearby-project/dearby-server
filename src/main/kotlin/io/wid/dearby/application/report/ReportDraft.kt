package io.wid.dearby.application.report

import io.wid.dearby.domain.report.ReportReason

// 신고할 때 보내는 값(POST /v1/reports/{도메인}). 대상 식별자는 도메인마다 다르고 그 도메인의 ReportTargetResolver가 읽는다:
// 프로필(profiles)은 handle, 팀 초대(team-invitations)는 invitationId. 도메인을 더하면 그 식별자 칸을 더한다.
// detail을 다듬는 규칙은 ReportService가, 기타 사유의 내용 필수는 Report가 본다
data class ReportDraft(
    val handle: String?,
    val reason: ReportReason,
    val detail: String?,
    val invitationId: java.util.UUID? = null,
    val reporterId: io.wid.dearby.domain.UserId? = null, // 신고하는 사람(ReportService가 채운다). 볼 수 있는 대상만 찾는 도메인(팀 초대)이 쓴다
)
