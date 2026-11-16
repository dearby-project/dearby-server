package io.wid.dearby.adaptor.web.v1.teams

import io.wid.dearby.application.team.TeamService
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 팀(docs/api/team.md). 팀 설정은 활동 주소 아래, 팀 하나는 /v1/teams/{teamId}, 내 팀은 활동 id로 가리키는 내 자원(/v1/my-teams/{activityId}),
// 초대는 /v1/team-invitations
@RestController
@RequestMapping("/v1")
class TeamController(private val teamService: TeamService) {

    @PermitAll
    @GetMapping("/activities/{activityId}/team-settings")
    fun settings(@PathVariable activityId: UUID, user: User?) =
        TeamSettingsResponse.from(teamService.settings(activityId, user))

    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/activities/{activityId}/team-settings")
    fun setSettings(@PathVariable activityId: UUID, @Valid @RequestBody request: TeamSettingsRequest, user: User) =
        TeamSettingsResponse.from(teamService.setSettings(user, activityId, request.toDraft()))

    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/activities/{activityId}/teams")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@PathVariable activityId: UUID, @Valid @RequestBody request: TeamRequest, user: User) =
        TeamResponse.from(teamService.create(user, activityId, request.name, request.intro))

    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/my-teams/{activityId}")
    fun mine(@PathVariable activityId: UUID, user: User) = TeamResponse.from(teamService.mine(user, activityId))

    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @GetMapping("/teams/{teamId}")
    fun get(@PathVariable teamId: UUID, user: User) = TeamResponse.from(teamService.get(user, teamId))

    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/teams/{teamId}")
    fun rename(@PathVariable teamId: UUID, @Valid @RequestBody request: TeamRequest, user: User) =
        TeamResponse.from(teamService.rename(user, teamId, request.name, request.intro))

    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @DeleteMapping("/teams/{teamId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun dissolve(@PathVariable teamId: UUID, user: User) = teamService.dissolve(user, teamId)

    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/teams/{teamId}/leader")
    fun transfer(@PathVariable teamId: UUID, @RequestBody request: LeaderRequest, user: User) =
        TeamResponse.from(teamService.transfer(user, teamId, request.userId))

    // 나가기(userId가 나) · 내보내기. 팀장이 나갈 때는 successor(넘길 팀원)를 준다
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @DeleteMapping("/teams/{teamId}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun removeMember(
        @PathVariable teamId: UUID,
        @PathVariable userId: UUID,
        @RequestParam("successor", required = false) successor: UUID?,
        user: User,
    ) = teamService.removeMember(user, teamId, userId, successor)
}
