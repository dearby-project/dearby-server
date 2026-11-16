package io.wid.dearby.adaptor.web.v1.teams

import io.wid.dearby.adaptor.web.v1.myactivities.ApplicantListResponse
import io.wid.dearby.adaptor.web.v1.myactivities.ApplicantResponse
import io.wid.dearby.adaptor.web.v1.myactivities.ApplicationRequest
import io.wid.dearby.adaptor.web.v1.myactivities.ApprovalRequest
import io.wid.dearby.application.team.TeamService
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 팀으로 지원하기와 팀의 선발(docs/api/team.md "팀으로 지원하기" · "팀의 선발"), 호스트의 팀 목록
@RestController
@RequestMapping("/v1")
@RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
class TeamApplicationController(private val teamService: TeamService) {

    // 팀장이 팀으로 지원한다(본문은 개인 신청과 같다: trackIds · answers). 이미 지원한 팀이면 구분 · 답을 바꾼다. 200과 팀
    @PostMapping("/teams/{teamId}/application")
    fun apply(
        @PathVariable teamId: UUID,
        @Valid @RequestBody(required = false) request: ApplicationRequest?,
        user: User,
    ) = TeamResponse.from(
        teamService.apply(user, teamId, request?.trackIds.orEmpty(), request?.answers?.map { it.toDraft() }),
    )

    // 팀 지원 취소(팀장, 활동 시작 전까지). 200과 팀(꾸리는 중)
    @DeleteMapping("/teams/{teamId}/application")
    fun cancel(@PathVariable teamId: UUID, user: User) = TeamResponse.from(teamService.cancelApplication(user, teamId))

    // 팀 단위 승인 · 거절(운영자 또는 participant.decide). 200과 그 팀원들의 신청자 줄
    @PutMapping("/teams/{teamId}/approval")
    fun decide(@PathVariable teamId: UUID, @RequestBody request: ApprovalRequest, user: User): ApplicantListResponse {
        val items = teamService.decide(user, teamId, request.status).map(ApplicantResponse::from)
        return ApplicantListResponse(items, items.size)
    }

    // 활동의 팀 목록(호스트)
    @GetMapping("/activities/{activityId}/teams")
    fun teams(@PathVariable activityId: UUID, user: User) =
        TeamListResponse(teamService.teams(user, activityId).map(TeamResponse::from))
}

data class TeamListResponse(val items: List<TeamResponse>, val totalCount: Int = items.size)
