package io.wid.dearby.application.report

import io.wid.dearby.domain.UserId
import java.util.UUID

// 찾은 신고 대상: 그 도메인 행의 id, 신고 시점에 사람이 알아보는 이름(프로필은 지금 핸들), 대상의 주인(자기 신고를 막는 데 쓴다. 프로필은 그 사용자)
data class ReportTarget(val id: UUID, val displayName: String, val ownerId: UserId)
