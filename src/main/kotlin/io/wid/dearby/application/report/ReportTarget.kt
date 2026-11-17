package io.wid.dearby.application.report

import io.wid.dearby.domain.UserId
import java.util.UUID

// 찾은 신고 대상: 그 도메인 행의 id, 신고 시점에 사람이 알아보는 이름(프로필은 지금 핸들), 대상의 주인(자기 신고를 막는 데 쓴다. 프로필은 그 사용자)
// content는 신고한 글의 사본(팀 초대의 메시지). 대상이 지워져도 운영자가 본다. 프로필은 null
data class ReportTarget(val id: UUID, val displayName: String, val ownerId: UserId, val content: String? = null)
