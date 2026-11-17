package io.wid.dearby.application.participation

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.participation.Application
import java.util.UUID

// 신청자 한 사람(#117 참가자 목록): 기본 프로필(프로필이 없으면 핸들 · 이름 · 사진이 null)과 신청. 저장소가 profiles를 읽기만 해서 준다
data class Applicant(
    val userId: UserId,
    val handle: String?,
    val name: String?,
    val imageKey: String?,
    val application: Application,
    val currentTeamId: UUID? = null, // 지금 든 팀(지원한 팀 · 활동 안 팀 · 호스트가 나눈 팀). 저장소가 team_members를 읽기만 해서 준다
)
