package io.wid.dearby.adaptor.web.v1.teams

import io.wid.dearby.application.team.TeamCandidate
import io.wid.dearby.application.team.TeamFormationService
import io.wid.dearby.domain.team.Team
import io.wid.dearby.domain.team.TeamInvitation
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 활동 안에서 팀 꾸리기와 호스트가 팀을 나누기(docs/api/team.md "활동 안에서 팀 꾸리기" · "호스트가 팀을 나누기")
@RestController
@RequestMapping("/v1")
class TeamFormationController(private val teamFormationService: TeamFormationService) {

    // 호스트가 팀을 만든다(팀원은 확정된 참가자, 수락 없이). 201과 팀(sizeWarning)
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PostMapping("/activities/{activityId}/host-teams")
    @ResponseStatus(HttpStatus.CREATED)
    fun hostCreate(@PathVariable activityId: UUID, @Valid @RequestBody request: HostTeamRequest, user: User) =
        TeamResponse.from(
            teamFormationService.hostCreate(
                user,
                activityId,
                request.name,
                request.intro,
                request.leaderId,
                request.memberIds,
            ),
        )

    // 호스트가 확정된 참가자를 그 팀에 넣거나 옮긴다. 200과 팀
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/teams/{teamId}/members/{userId}")
    fun assign(@PathVariable teamId: UUID, @PathVariable userId: UUID, user: User) =
        TeamResponse.from(teamFormationService.assign(user, teamId, userId))

    // 합류 요청(활동 안 팀 꾸리기 기간의 팀이 없는 확정된 참가자). 201과 요청
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/teams/{teamId}/join-requests")
    @ResponseStatus(HttpStatus.CREATED)
    fun requestToJoin(
        @PathVariable teamId: UUID,
        @Valid @RequestBody(required = false) request: JoinRequestRequest?,
        user: User,
    ) = InvitationResponse.from(teamFormationService.requestToJoin(user, teamId, request?.message))

    // "초대 받지 않기"(활동 id로 가리키는 내 설정)
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/team-opt-outs/{activityId}")
    fun optOut(@PathVariable activityId: UUID, user: User) =
        TeamOptOutResponse(activityId, teamFormationService.optedOut(user, activityId))

    @RolesAllowed(UserRole.Name.USER)
    @PutMapping("/team-opt-outs/{activityId}")
    fun setOptOut(@PathVariable activityId: UUID, user: User) =
        TeamOptOutResponse(activityId, teamFormationService.setOptOut(user, activityId, true))

    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/team-opt-outs/{activityId}")
    fun clearOptOut(@PathVariable activityId: UUID, user: User) =
        TeamOptOutResponse(activityId, teamFormationService.setOptOut(user, activityId, false))

    // 팀 찾기 목록(기간 안의 확정된 참가자, 호스트)
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @GetMapping("/activities/{activityId}/team-candidates")
    fun candidates(@PathVariable activityId: UUID, user: User): TeamCandidateListResponse {
        val items = teamFormationService.candidates(user, activityId)
        return TeamCandidateListResponse(items, items.size)
    }
}

data class HostTeamRequest(
    @field:NotBlank @field:Size(max = Team.NAME_MAX_LENGTH) val name: String,
    @field:Size(max = Team.INTRO_MAX_LENGTH) val intro: String? = null,
    val leaderId: UUID? = null,
    @field:Size(max = 50) val memberIds: List<UUID> = emptyList(),
)

data class JoinRequestRequest(@field:Size(max = TeamInvitation.MESSAGE_MAX_LENGTH) val message: String? = null)

data class TeamOptOutResponse(val activityId: UUID, val optedOut: Boolean)

data class TeamCandidateListResponse(val items: List<TeamCandidate>, val totalCount: Int)
