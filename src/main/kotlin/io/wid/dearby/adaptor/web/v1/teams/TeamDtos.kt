package io.wid.dearby.adaptor.web.v1.teams

import io.wid.dearby.adaptor.web.v1.activities.MomentRangeRequest
import io.wid.dearby.adaptor.web.v1.activities.MomentRangeResponse
import io.wid.dearby.adaptor.web.v1.profiles.PublicContactResponse
import io.wid.dearby.application.team.InvitationView
import io.wid.dearby.application.team.MyInvitations
import io.wid.dearby.application.team.TeamPerson
import io.wid.dearby.application.team.TeamSettingsDraft
import io.wid.dearby.application.team.TeamSettingsView
import io.wid.dearby.application.team.TeamSizeWarning
import io.wid.dearby.application.team.TeamView
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.team.InvitationKind
import io.wid.dearby.domain.team.InvitationStatus
import io.wid.dearby.domain.team.Team
import io.wid.dearby.domain.team.TeamApplyMode
import io.wid.dearby.domain.team.TeamInvitation
import io.wid.dearby.domain.team.TeamOrigin
import io.wid.dearby.domain.team.TeamSettings
import io.wid.dearby.domain.team.TeamStatus
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.OffsetDateTime
import java.util.UUID

// 팀 API의 본문과 응답(docs/api/team.md)

data class TeamSettingsRequest(
    val applyMode: TeamApplyMode = TeamApplyMode.INDIVIDUAL,
    @field:Min(1) @field:Max(TeamSettings.MAX_MEMBERS.toLong()) val minMembers: Int? = null,
    @field:Min(1) @field:Max(TeamSettings.MAX_MEMBERS.toLong()) val maxMembers: Int? = null,
    val inActivity: Boolean = false,
    @field:Valid val formation: MomentRangeRequest? = null,
) {
    fun toDraft() = TeamSettingsDraft(
        applyMode,
        minMembers,
        maxMembers,
        inActivity,
        formation?.toRange() ?: MomentRange.UNKNOWN,
    )
}

data class TeamSettingsResponse(
    val applyMode: TeamApplyMode,
    val minMembers: Int?,
    val maxMembers: Int?,
    val inActivity: Boolean,
    val formation: MomentRangeResponse, // 저장한 기간(비운 쪽은 null)
    val formationPeriod: MomentRangeResponse, // 비운 쪽을 활동 기간으로 채운 기간
    val formationOpen: Boolean, // 지금 활동 안에서 팀을 꾸릴 수 있는지
) {
    companion object {
        fun from(view: TeamSettingsView) = with(view.settings) {
            TeamSettingsResponse(
                applyMode,
                minMembers,
                maxMembers,
                inActivity,
                MomentRangeResponse.from(formation),
                MomentRangeResponse.from(view.formationPeriod),
                view.formationOpen,
            )
        }
    }
}

data class TeamRequest(
    @field:NotBlank @field:Size(max = Team.NAME_MAX_LENGTH) val name: String,
    @field:Size(max = Team.INTRO_MAX_LENGTH) val intro: String? = null,
)

// 팀장. 호스트는 null로 팀장을 비울 수 있다
data class LeaderRequest(val userId: UUID? = null)

// 초대: handle이나 userId 가운데 하나(둘 다 오면 userId)
data class InvitationRequest(
    @field:Size(max = 30) val handle: String? = null,
    val userId: UUID? = null,
    @field:Size(max = TeamInvitation.MESSAGE_MAX_LENGTH) val message: String? = null,
)

data class AnswerRequest(
    val status: InvitationStatus,
    @field:Size(max = TeamInvitation.MESSAGE_MAX_LENGTH) val reply: String? = null,
)

data class TeamPersonResponse(val userId: UUID, val handle: String, val name: String, val imageUrl: String?) {
    companion object {
        fun from(person: TeamPerson) = TeamPersonResponse(person.userId, person.handle, person.name, person.imageUrl)
    }
}

data class TeamMemberResponse(
    val userId: UUID,
    val handle: String,
    val name: String,
    val imageUrl: String?,
    val leader: Boolean,
    val joinedAt: OffsetDateTime,
    // 내게 보이는 그 팀원의 연락처(지원 전 팀에서 내가 팀원일 때 다른 팀원만, 그 밖은 null): 공개 연락처와 그 팀원이 내게 건넨 명함의 연락처
    val contacts: List<PublicContactResponse>?,
    val receivedCardId: UUID?, // 그 팀원이 내게 건넨 명함(GET /v1/received-cards/{id}). 없거나 거뒀으면 null
)

data class TeamResponse(
    val id: UUID,
    val activityId: UUID,
    val name: String,
    val intro: String?,
    val origin: TeamOrigin,
    val status: TeamStatus,
    val leaderId: UUID?,
    val members: List<TeamMemberResponse>,
    val invitations: List<InvitationResponse>,
    val minMembers: Int?,
    val maxMembers: Int?,
    val editable: Boolean,
    val appliedAt: OffsetDateTime?,
    val createdAt: OffsetDateTime,
    val sizeWarning: TeamSizeWarning?, // 팀원 수가 인원 범위 밖이면(호스트 배정의 경고, 막지 않는다)
    val selfRecorded: Boolean, // 바깥에서 지원하는 활동(수집한 활동)의 팀: 팀장이 팀의 기록을 남긴다(docs/api/team.md "수집한 활동의 팀")
) {
    companion object {
        fun from(view: TeamView) = with(view.team) {
            TeamResponse(
                id = id,
                activityId = activityId,
                name = name,
                intro = intro,
                origin = origin,
                status = status,
                leaderId = leaderId,
                members = view.members.map {
                    TeamMemberResponse(
                        it.member.userId,
                        it.handle,
                        it.name,
                        it.imageUrl,
                        it.leader,
                        it.member.joinedAt,
                        it.contacts?.contacts?.map { contact ->
                            PublicContactResponse(
                                contact.type.apiName,
                                contact.value,
                                contact.externalId,
                                contact.isVerified.takeIf { contact.type.verifiable },
                            )
                        },
                        it.contacts?.receivedCardId,
                    )
                },
                invitations = view.invitations.map(InvitationResponse::from),
                minMembers = view.minMembers,
                maxMembers = view.maxMembers,
                editable = view.editable,
                appliedAt = appliedAt,
                createdAt = createdAt,
                sizeWarning = view.sizeWarning,
                selfRecorded = view.selfRecorded,
            )
        }
    }
}

data class InvitationTeamResponse(val id: UUID, val activityId: UUID, val name: String, val origin: TeamOrigin)

data class InvitationResponse(
    val id: UUID,
    val kind: InvitationKind,
    val status: InvitationStatus,
    val team: InvitationTeamResponse,
    val user: TeamPersonResponse?, // 팀원이 될 사람(초대받은 사람, 요청한 사람)
    val sender: TeamPersonResponse?,
    val message: String?,
    val reply: String?,
    val createdAt: OffsetDateTime,
    val answeredAt: OffsetDateTime?,
) {
    companion object {
        fun from(view: InvitationView) = with(view.invitation) {
            InvitationResponse(
                id = id,
                kind = kind,
                status = status,
                team = InvitationTeamResponse(view.team.id, view.team.activityId, view.team.name, view.team.origin),
                user = view.user?.let(TeamPersonResponse::from),
                sender = view.sender?.let(TeamPersonResponse::from),
                message = message,
                reply = reply,
                createdAt = createdAt,
                answeredAt = answeredAt,
            )
        }
    }
}

data class MyInvitationsResponse(val received: List<InvitationResponse>, val sent: List<InvitationResponse>) {
    companion object {
        fun from(mine: MyInvitations) =
            MyInvitationsResponse(mine.received.map(InvitationResponse::from), mine.sent.map(InvitationResponse::from))
    }
}
