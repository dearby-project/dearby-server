package io.wid.dearby.adaptor.web.v1.teams

import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.team.TeamService
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.team.InvitationStatus
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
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
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 팀 초대 · 합류 요청(docs/api/team.md "초대와 합류 요청")
@RestController
@RequestMapping("/v1")
class TeamInvitationController(private val teamService: TeamService, private val profileService: ProfileService) {

    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/teams/{teamId}/invitations")
    @ResponseStatus(HttpStatus.CREATED)
    fun invite(
        @PathVariable teamId: UUID,
        @Valid @RequestBody request: InvitationRequest,
        user: User,
    ): InvitationResponse {
        val invitee = request.userId
            ?: request.handle?.let { profileService.findByHandle(it).userId }
            ?: throw InvalidInputException("요청 값이 올바르지 않습니다: handle")
        return InvitationResponse.from(teamService.invite(user, teamId, invitee, request.message))
    }

    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/team-invitations/me")
    fun myInvitations(user: User) = MyInvitationsResponse.from(teamService.myInvitations(user))

    // 답하기: status는 ACCEPTED · DECLINED
    @RolesAllowed(UserRole.Name.USER)
    @PutMapping("/team-invitations/{invitationId}")
    fun answer(
        @PathVariable invitationId: UUID,
        @Valid @RequestBody request: AnswerRequest,
        user: User,
    ): InvitationResponse {
        val accept = when (request.status) {
            InvitationStatus.ACCEPTED -> true
            InvitationStatus.DECLINED -> false
            else -> throw InvalidInputException("요청 값이 올바르지 않습니다: status")
        }
        return InvitationResponse.from(teamService.answer(user, invitationId, accept, request.reply))
    }

    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/team-invitations/{invitationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun cancel(@PathVariable invitationId: UUID, user: User) = teamService.cancel(user, invitationId)
}
