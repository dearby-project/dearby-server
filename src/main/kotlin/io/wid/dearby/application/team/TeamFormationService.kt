package io.wid.dearby.application.team

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.block.BlockService
import io.wid.dearby.application.notification.NotificationDraft
import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.team.required.TeamRepository
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.notification.NotificationType
import io.wid.dearby.domain.participation.ApprovalStatus
import io.wid.dearby.domain.team.InvitationKind
import io.wid.dearby.domain.team.Team
import io.wid.dearby.domain.team.TeamId
import io.wid.dearby.domain.team.TeamInvitation
import io.wid.dearby.domain.team.TeamOrigin
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import java.util.UUID

// 활동 안에서 팀 꾸리기와 호스트가 팀을 나누기(docs/api/team.md "활동 안에서 팀 꾸리기" · "호스트가 팀을 나누기", 계약 02 같은 절).
// 판정 · 보기는 TeamService의 것을 함께 쓴다(같은 패키지). 호스트의 배정은 연락처 조건과 수락이 없고 기간의 제한도 받지 않는다
@Service
@Suppress("LongParameterList") // 부르는 도메인마다 하나다
class TeamFormationService(
    private val teamService: TeamService,
    private val teamRepository: TeamRepository,
    private val activityService: ActivityService,
    private val participationService: ParticipationService,
    private val profileService: ProfileService,
    private val blockService: BlockService,
    private val authorityService: AuthorityService,
    private val notificationService: NotificationService,
    private val uploadService: UploadService,
) {

    /**
     * 호스트가 팀을 만든다(운영자 또는 participant.decide). 팀원은 확정된 참가자이고 다른 팀에 있었으면 이 팀으로 옮긴다. 팀장은 팀원 가운데 하나이거나
     * 없다. 인원 범위를 벗어나도 막지 않는다(응답의 sizeWarning). 배정된 사람에게 TEAM_ASSIGNED를 알린다.
     * @throws ConflictException 확정된 참가자가 아닌 사람(NOT_PARTICIPANT)
     * @throws InvalidInputException 팀원이 아닌 팀장
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class, InvalidInputException::class)
    fun hostCreate(
        user: User,
        activityId: ActivityId,
        name: String,
        intro: String?,
        leaderId: UserId?,
        memberIds: List<UserId>,
    ): TeamView {
        authorityService.require(user, Permission.PARTICIPANT_DECIDE, Scope.activity(activityId))
        activityService.get(activityId, user)
        val members = memberIds.distinct()
        if (leaderId != null && leaderId !in members) throw InvalidInputException("요청 값이 올바르지 않습니다: leaderId")
        val team = teamService.inTransaction {
            activityService.lockForRecord(activityId)
            members.forEach { teamService.requireConfirmed(activityId, it) }
            members.forEach { detach(activityId, it) }
            val team = Team.create(
                UUID.randomUUID(),
                activityId,
                name,
                intro,
                leaderId,
                TeamOrigin.HOST,
                members,
                teamService.now(),
            )
            teamRepository.create(team, teamService.now())
            team
        }
        members.forEach { notifyAssigned(team, it) }
        return teamService.view(team, user)
    }

    /**
     * 호스트가 확정된 참가자를 팀에 넣거나 다른 팀에서 옮긴다(수락 없이, 기간과 관계없이). 이미 그 팀원이면 그대로다. 그 사람에게 TEAM_ASSIGNED를 알린다.
     * @throws ConflictException 확정된 참가자가 아닐 때(NOT_PARTICIPANT)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class)
    fun assign(user: User, teamId: TeamId, memberId: UserId): TeamView {
        val activityId = teamRepository.find(teamId)?.activityId ?: throw teamService.teamNotFound(teamId)
        authorityService.require(user, Permission.PARTICIPANT_DECIDE, Scope.activity(activityId))
        val (team, moved) = teamService.inTransaction {
            activityService.lockForRecord(activityId)
            teamService.requireConfirmed(activityId, memberId)
            val current = teamRepository.findForUpdate(teamId) ?: throw teamService.teamNotFound(teamId)
            if (current.has(memberId)) return@inTransaction current to false
            detach(activityId, memberId)
            current.joined(memberId, teamService.now()).also { teamRepository.update(it, teamService.now()) } to true
        }
        if (moved) notifyAssigned(team, memberId)
        return teamService.view(team, user)
    }

    /**
     * 팀이 없는 확정된 참가자가 팀에 합류를 요청한다(활동 안 팀 꾸리기 기간, 메시지 300자). 그 팀의 팀장이 수락해야 팀원이 된다(PUT /v1/team-invitations/{id}).
     * 팀장이 없는 팀(호스트가 나눈 팀)에는 요청할 수 없다. 팀장에게 TEAM_JOIN_REQUESTED를 알린다.
     * @throws ConflictException TEAM_LOCKED(기간 밖), NOT_PARTICIPANT, ALREADY_IN_TEAM, TEAM_FULL, ALREADY_REQUESTED, TOO_MANY_INVITATIONS,
     *   NO_TEAM_LEADER, USER_BLOCKED(내가 팀장을 차단), CANNOT_REQUEST(팀장이 나를 차단)
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    fun requestToJoin(user: User, teamId: TeamId, message: String?): InvitationView {
        val (team, request) = teamService.inTransaction {
            val activityId = teamRepository.find(teamId)?.activityId ?: throw teamService.teamNotFound(teamId)
            val activity = activityService.lockForRecord(activityId)
            val team = teamRepository.findForUpdate(teamId) ?: throw teamService.teamNotFound(teamId)
            if (!teamService.settingsOf(activityId).formationOpen(activity, teamService.seoulNow())) {
                throw teamService.teamLocked(activityId)
            }
            teamService.requireConfirmed(activityId, user.id)
            teamService.requireNoTeam(activityId, user.id)
            val leaderId = team.leaderId ?: throw ConflictException(
                "팀장이 없는 팀입니다. 호스트에게 요청해 주세요",
                "No leader: $teamId",
                "NO_TEAM_LEADER",
            )
            if (blockService.blocks(user.id, leaderId)) throw blockService.blockedByMe(user.id, leaderId)
            if (blockService.blocks(leaderId, user.id)) {
                throw ConflictException("합류를 요청할 수 없는 팀입니다", "Blocked by leader: $teamId", "CANNOT_REQUEST")
            }
            teamService.requireRoom(team)
            if (teamRepository.findPending(teamId, user.id) != null) {
                throw ConflictException("이미 요청했습니다", "Already requested: $teamId ${user.id}", "ALREADY_REQUESTED")
            }
            teamService.requireSendable(user.id)
            val request = TeamInvitation.create(
                UUID.randomUUID(),
                team,
                InvitationKind.JOIN_REQUEST,
                user.id,
                user.id,
                message,
                teamService.now(),
            )
            teamRepository.createInvitation(request)
            team to request
        }
        notifyJoinRequested(team, request)
        return teamService.invitationView(request, team)
    }

    /**
     * "초대 받지 않기"를 켜거나(optOut) 끈다. 켜면 팀 찾기 목록에서 빠지고 초대를 받지 않는다. 그 활동의 참가 기록이 있어야 한다.
     * @throws NotFoundException 참가 기록이 없을 때(MY_ACTIVITY_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    fun setOptOut(user: User, activityId: ActivityId, optOut: Boolean): Boolean {
        activityService.get(activityId, user)
        if (!optOut) {
            teamRepository.optIn(user.id, activityId)
            return false
        }
        if (!teamService.inTransaction { teamRepository.optOut(user.id, activityId, teamService.now()) }) {
            throw NotFoundException("담은 활동이 아닙니다", "My activity not found: $activityId", "MY_ACTIVITY_NOT_FOUND")
        }
        return true
    }

    // 내가 "초대 받지 않기"를 켰는지
    fun optedOut(user: User, activityId: ActivityId): Boolean = user.id in teamRepository.findOptedOut(activityId)

    /**
     * 팀 찾기 목록(계약 "확정된 참가자끼리는 서로의 표시 이름, 한 줄 소개, 팀이 있는지를 봅니다. 연락처는 보이지 않습니다"): 그 활동의 확정된 참가자(신청 순).
     * 참가자는 활동 안 팀 꾸리기 기간에만 보고, 나 · "초대 받지 않기"를 켠 사람 · 차단한 사이(어느 쪽이든)는 빠진다. 호스트(운영자, participant.view ·
     * participant.decide)는 언제나 모두를 보고 optedOut이 실린다(아직 팀이 없는 참가자를 보는 데 쓴다).
     * @throws ForbiddenException 호스트도, 기간 안의 확정된 참가자도 아닐 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    fun candidates(user: User, activityId: ActivityId): List<TeamCandidate> {
        val activity = activityService.get(activityId, user).activity
        val host = teamService.isHost(user, activityId)
        val open = teamService.settingsOf(activityId).formationOpen(activity, teamService.seoulNow())
        if (!host && !(open && teamService.confirmed(activityId, user.id))) {
            throw ForbiddenException("팀 찾기는 활동 안 팀 꾸리기 기간의 참가자만 봅니다", "Candidates by ${user.id}: $activityId")
        }
        val confirmed = participationService.applicantsOf(activityId)
            .filter { it.application.status == ApprovalStatus.APPROVED }
            .map { it.userId }
        val optedOut = teamRepository.findOptedOut(activityId)
        val teams = teamRepository.findByActivity(activityId)
        val hidden = if (host) emptySet() else blockService.hiddenFrom(user.id, confirmed)
        return confirmed
            .filter { host || (it != user.id && it !in optedOut && it !in hidden) }
            .mapNotNull { userId ->
                val profile = profileService.findProfile(userId) ?: return@mapNotNull null
                val team = teams.firstOrNull { it.has(userId) }
                TeamCandidate(
                    userId = userId,
                    handle = profile.handle,
                    name = profile.name,
                    imageUrl = uploadService.publicUrl(profile.imageKey),
                    bio = profile.publicView().bio,
                    teamId = team?.id,
                    teamName = team?.name,
                    optedOut = (userId in optedOut).takeIf { host },
                )
            }
    }

    // 그 사람이 든 팀에서 뺀다(호스트가 옮길 때). 빈 팀은 지우고 팀장이 빠지면 팀장이 없다
    private fun detach(activityId: ActivityId, userId: UserId) {
        val current = teamRepository.findByMember(activityId, userId) ?: return
        val locked = teamRepository.findForUpdate(current.id) ?: return
        val after = locked.without(userId)
        // 지원한 팀에서 옮기면 신청은 그대로 두고 팀 묶음만 푼다(docs/api/team.md "지원한 팀에서 빠질 때")
        participationService.leaveTeam(userId, activityId, locked.id)
        if (after.members.isEmpty()) {
            teamRepository.delete(
                locked.id,
            )
        } else {
            teamRepository.update(after, teamService.now())
        }
    }

    private fun notifyAssigned(team: Team, userId: UserId) {
        val text = "${team.name} 팀에 배정됐어요"
        notificationService.notify(
            userId,
            NotificationDraft(
                type = NotificationType.TEAM_ASSIGNED,
                subject = team.name,
                message = text,
                pushTitle = text,
                pushBody = "팀원을 확인해 보세요",
                activityId = team.activityId,
                data = mapOf("teamId" to team.id.toString()),
            ),
        )
    }

    private fun notifyJoinRequested(team: Team, request: TeamInvitation) {
        val leaderId = team.leaderId ?: return
        val requester = profileService.findProfile(request.userId) ?: return
        val text = "${requester.name}님이 ${team.name} 팀에 합류를 요청했어요"
        notificationService.notify(
            leaderId,
            NotificationDraft(
                type = NotificationType.TEAM_JOIN_REQUESTED,
                subject = requester.name,
                message = text,
                pushTitle = text,
                pushBody = request.message ?: "요청을 확인해 보세요",
                activityId = team.activityId,
                iconUrl = uploadService.publicUrl(requester.imageKey),
                data = mapOf("teamId" to team.id.toString(), "invitationId" to request.id.toString()),
            ),
        )
    }
}

// 팀 찾기 목록의 한 사람: 늘 보이는 것(핸들 · 닉네임 · 사진), 공개로 켠 한 줄 소개, 든 팀. optedOut은 호스트에게만
data class TeamCandidate(
    val userId: UserId,
    val handle: String,
    val name: String,
    val imageUrl: String?,
    val bio: String?,
    val teamId: TeamId?,
    val teamName: String?,
    val optedOut: Boolean?,
)
