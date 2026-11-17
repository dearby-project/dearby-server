package io.wid.dearby.application.team

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.block.BlockService
import io.wid.dearby.application.card.CardGrantService
import io.wid.dearby.application.card.SeenContacts
import io.wid.dearby.application.contactshare.ContactShareService
import io.wid.dearby.application.notification.NotificationDraft
import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.application.participation.ApplicantView
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.participation.SelectionService
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.team.required.TeamRepository
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.JoinMode
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.applicationform.AnswerDraft
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.notification.NotificationType
import io.wid.dearby.domain.participation.ApprovalStatus
import io.wid.dearby.domain.team.InvitationKind
import io.wid.dearby.domain.team.Team
import io.wid.dearby.domain.team.TeamApplyMode
import io.wid.dearby.domain.team.TeamId
import io.wid.dearby.domain.team.TeamInvitation
import io.wid.dearby.domain.team.TeamInvitationId
import io.wid.dearby.domain.team.TeamOrigin
import io.wid.dearby.domain.team.TeamSettings
import io.wid.dearby.domain.team.TeamStatus
import io.wid.dearby.domain.team.started
import io.wid.dearby.domain.team.teamDeadlinePassed
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID

// 팀(docs/api/team.md, 계약 02 "## 팀"): 활동의 팀 설정, 지원 전 팀 꾸리기(연락처를 나눈 사이끼리), 초대와 답.
// activity · participation · profile · card · contactshare · block · authority · notification을 한 방향으로 부르고 그쪽은 team을 모른다.
// 쓰기는 트랜잭션 안에서 활동 행을 key share로 잡고(관리자의 활동 고치기 · 지우기와 차례), 팀 행을 잠근 뒤 한다(팀원 수 · 팀장).
// 알림은 트랜잭션을 끝낸 뒤 남긴다
@Service
@Suppress("TooManyFunctions", "LongParameterList") // 공개 함수 하나가 팀의 쓰임새 하나다, 부르는 도메인마다 하나다
class TeamService(
    private val teamRepository: TeamRepository,
    private val activityService: ActivityService,
    private val participationService: ParticipationService,
    private val selectionService: SelectionService,
    private val profileService: ProfileService,
    private val cardGrantService: CardGrantService,
    private val contactShareService: ContactShareService,
    private val blockService: BlockService,
    private val authorityService: AuthorityService,
    private val notificationService: NotificationService,
    private val uploadService: UploadService,
    private val transactionTemplate: TransactionTemplate,
) {

    /**
     * 그 활동의 팀 설정(설정하지 않았으면 개인 지원만). 활동을 볼 수 있으면 누구나 본다.
     * @throws NotFoundException 없는 활동이거나 열리지 않을 때
     */
    @Throws(NotFoundException::class)
    fun settings(activityId: ActivityId, viewer: User?): TeamSettingsView {
        val activity = activityService.get(activityId, viewer).activity
        val settings = settingsOf(activityId)
        return TeamSettingsView(
            settings,
            settings.formationPeriod(activity),
            settings.formationOpen(activity, seoulNow()),
        )
    }

    /**
     * 팀 설정을 통째로 바꾼다. 운영자이거나 activity.edit. 팀을 받거나 활동 안 팀 꾸리기를 켜는 것은 앱에서 신청받는 활동만이다.
     * @throws InvalidInputException 칸 규칙(TeamSettings)
     * @throws ConflictException 바깥 신청 활동에 팀(NOT_APP_JOIN)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, InvalidInputException::class, ConflictException::class)
    fun setSettings(user: User, activityId: ActivityId, draft: TeamSettingsDraft): TeamSettingsView {
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(activityId))
        inTransaction {
            val activity = activityService.lockForRecord(activityId)
            val settings = TeamSettings(
                activityId,
                draft.applyMode,
                draft.minMembers,
                draft.maxMembers,
                draft.inActivity,
                draft.formation,
            )
            if ((settings.acceptsTeams || settings.inActivity) && activity.joining.mode == JoinMode.EXTERNAL) {
                throw notAppJoin(activityId)
            }
            teamRepository.saveSettings(settings, user.id, now())
        }
        return settings(activityId, user)
    }

    /**
     * 지원 전 팀을 만든다(계약 "팀 꾸리기"): 만든 회원이 팀장이자 첫 팀원이다. 팀을 받는 활동(지원 방식 TEAM · EITHER)에서 모집 마감 전에만.
     * 이미 그 활동의 팀에 들었거나 개인으로 지원(대기 · 확정)했으면 만들 수 없다.
     * @throws ConflictException 팀을 받지 않음(TEAMS_NOT_ACCEPTED), 마감 지남(TEAM_LOCKED), 이미 팀에 듦(ALREADY_IN_TEAM),
     *   이미 지원함(ALREADY_APPLIED)
     * @throws InvalidInputException 이름 · 소개 규칙
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    fun create(user: User, activityId: ActivityId, name: String, intro: String?): TeamView {
        activityService.get(activityId, user)
        val team = inTransaction {
            val activity = activityService.lockForRecord(activityId)
            val settings = settingsOf(activityId)
            requireNoTeam(activityId, user.id)
            // 활동 안 팀 꾸리기 기간의 확정된 참가자는 활동 안 팀을, 그 밖에는 지원 전 팀을 만든다
            val origin = if (settings.formationOpen(activity, seoulNow()) && confirmed(activityId, user.id)) {
                TeamOrigin.IN_ACTIVITY
            } else {
                // 바깥에서 지원하는 활동(수집한 활동)에는 팀 설정 없이도 지원 전 팀을 꾸린다(계약 "수집한 활동의 팀")
                if (!settings.acceptsTeams && !selfRecorded(activity)) throw teamsNotAccepted(activityId)
                if (activity.teamDeadlinePassed(seoulNow())) throw teamLocked(activityId)
                requireNotApplied(activityId, user.id)
                TeamOrigin.PRE_APPLY
            }
            val team = Team.create(UUID.randomUUID(), activityId, name, intro, user.id, origin, listOf(user.id), now())
            teamRepository.create(team, now())
            team
        }
        return view(team, user)
    }

    /**
     * 팀 하나. 팀원, 그 팀의 기다리는 초대를 받은 사람, 호스트(운영자, participant.view)가 본다. 그 밖에는 없는 팀과 같다.
     * @throws NotFoundException 없거나 볼 수 없는 팀(TEAM_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    fun get(user: User, teamId: TeamId): TeamView {
        val team = teamRepository.find(teamId) ?: throw teamNotFound(teamId)
        val visible = team.has(user.id) || isHost(user, team.activityId) ||
            teamRepository.findPending(teamId, user.id) != null
        if (!visible) throw teamNotFound(teamId)
        return view(team, user)
    }

    /**
     * 그 활동에서 내가 든 팀.
     * @throws NotFoundException 팀에 들지 않았을 때(TEAM_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    fun mine(user: User, activityId: ActivityId): TeamView {
        val team = teamRepository.findByMember(activityId, user.id) ?: throw teamNotFound(null)
        return view(team, user)
    }

    /**
     * 팀 이름 · 소개를 고친다. 팀장이 고칠 수 있을 때(TeamPhase)만.
     * @throws ForbiddenException 팀장이 아닐 때(NOT_TEAM_LEADER)
     * @throws ConflictException 고칠 수 없는 때(TEAM_LOCKED)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class, InvalidInputException::class)
    fun rename(user: User, teamId: TeamId, name: String, intro: String?): TeamView {
        val team = inTransaction {
            val (activity, team) = lockedTeam(user, teamId)
            if (!isHost(user, team.activityId)) {
                requireLeader(team, user.id)
                requireEditable(activity, team)
            }
            team.renamed(name, intro).also { teamRepository.update(it, now()) }
        }
        return view(team, user)
    }

    /**
     * 팀장을 넘긴다(그 팀의 팀원에게). 고칠 수 있는 때만이다(마감 뒤에는 나가면서 넘기기 leave(successor)로).
     * @throws ForbiddenException 팀장이 아닐 때
     * @throws InvalidInputException 팀원이 아닌 사람
     * @throws ConflictException 고칠 수 없는 때(TEAM_LOCKED)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class, InvalidInputException::class)
    fun transfer(user: User, teamId: TeamId, leaderId: UserId?): TeamView {
        val team = inTransaction {
            val (activity, team) = lockedTeam(user, teamId)
            // 호스트는 기간과 관계없이 팀장을 정하거나 비운다(계약 "호스트는 팀장을 지정할 수 있습니다")
            if (!isHost(user, team.activityId)) {
                requireLeader(team, user.id)
                requireEditable(activity, team)
                if (leaderId == null) throw InvalidInputException("요청 값이 올바르지 않습니다: userId")
            }
            team.ledBy(leaderId).also { teamRepository.update(it, now()) }
        }
        return view(team, user)
    }

    /**
     * 팀을 해체한다(지운다, 초대도 함께). 지원하지 않은 지원 전 팀의 팀장만(지원한 팀은 지원 취소를 먼저 한다).
     * @throws ForbiddenException 팀장이 아닐 때
     * @throws ConflictException 지원한 팀(TEAM_APPLIED)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class)
    fun dissolve(user: User, teamId: TeamId) {
        inTransaction {
            val (_, team) = lockedTeam(user, teamId)
            if (!isHost(user, team.activityId)) requireLeader(team, user.id)
            if (team.status == TeamStatus.APPLIED) throw teamApplied(teamId)
            teamRepository.delete(teamId)
        }
    }

    /**
     * 팀원이 나가거나(memberId가 나) 팀장이 팀원을 내보낸다. 팀장은 넘길 사람(successor)을 주어야 나간다(혼자면 팀이 해체된다).
     * 내보내기는 고칠 수 있는 때만, 스스로 나가기는 언제나다(계약 "지원한 뒤의 변경").
     * @throws ForbiddenException 팀장이 아닌데 남을 내보낼 때
     * @throws ConflictException 팀장이 넘길 사람 없이 나갈 때(LEADER_MUST_TRANSFER), 고칠 수 없는 때 내보내기(TEAM_LOCKED)
     * @throws NotFoundException 팀원이 아닌 사람(TEAM_MEMBER_NOT_FOUND)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class, InvalidInputException::class)
    fun removeMember(user: User, teamId: TeamId, memberId: UserId, successor: UserId?) {
        inTransaction<Team?> {
            val (activity, team) = lockedTeam(user, teamId)
            if (!team.has(memberId)) throw memberNotFound(teamId, memberId)
            val self = memberId == user.id
            val host = requireCanRemove(user, activity, team, self)
            val leaderLeaving = self && team.isLeader(user.id)
            if (leaderLeaving && team.members.size > 1 && successor == null) {
                throw ConflictException(
                    "팀장은 다른 팀원에게 팀장을 넘긴 뒤에 나갈 수 있습니다",
                    "Leader leaving without successor: $teamId",
                    "LEADER_MUST_TRANSFER",
                )
            }
            val handedOver = if (leaderLeaving && successor != null) team.ledBy(successor) else team
            val after = handedOver.without(memberId)
            if (after.members.isEmpty()) teamRepository.delete(teamId) else teamRepository.update(after, now())
            // 지원한 팀에서 나가면 그 사람의 신청만 취소되고 팀은 남는다(계약 "본인의 신청만 취소되고 팀은 유지").
            // 신청이 남는 때(호스트가 뺌, 활동 안 팀 꾸리기 기간)는 팀 묶음만 푼다(docs/api/team.md "지원한 팀에서 빠질 때")
            if (team.status == TeamStatus.APPLIED) {
                if (!host && leavesApplication(activity, team)) {
                    participationService.remove(memberId, team.activityId)
                } else {
                    participationService.leaveTeam(memberId, team.activityId, team.id)
                }
            }
            after.takeIf {
                team.status == TeamStatus.APPLIED && it.members.isNotEmpty() &&
                    !settingsOf(activity.id).fits(it.members.size)
            }
        }?.let(::notifyBelowMin)
    }

    // 나가기 · 내보내기를 할 수 있는지 보고 호스트의 내보내기인지 돌려준다. 호스트가 나눈 팀은 활동 안 팀 꾸리기를 켜야 스스로 나온다
    // (계약 "꺼져 있으면 참가자는 팀을 스스로 옮기거나 나올 수 없습니다")
    private fun requireCanRemove(user: User, activity: Activity, team: Team, self: Boolean): Boolean {
        if (self) {
            if (team.origin == TeamOrigin.HOST && !settingsOf(activity.id).inActivity) throw teamLocked(activity.id)
            return false
        }
        if (isHost(user, team.activityId)) return true
        requireLeader(team, user.id)
        requireEditable(activity, team)
        return false
    }

    /**
     * 초대한다(팀장이 회원을, 메시지 300자까지). 지원 전 팀은 서로 연락처가 공개된 회원만(서로 명함을 건넨 사이이거나, 같은 활동의 참가자 목록에서
     * 서로 켠 사이). 차단한 사이, 이미 그 활동의 팀에 든 사람 · 지원한 사람은 초대할 수 없다. 팀원이 최대 인원이면 초대할 수 없고, 한 사람이 답을
     * 기다리는 초대는 10건까지다. 받은 사람에게 TEAM_INVITED를 알린다.
     * @throws ConflictException NOT_CONNECTED, USER_BLOCKED, ALREADY_IN_TEAM, ALREADY_APPLIED, TEAM_FULL, ALREADY_INVITED,
     *   TOO_MANY_INVITATIONS, TEAM_LOCKED
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class, InvalidInputException::class)
    fun invite(user: User, teamId: TeamId, inviteeId: UserId, message: String?): InvitationView {
        if (inviteeId == user.id) throw InvalidInputException("자기 자신은 초대할 수 없습니다", "Invite self: ${user.id}")
        val (team, invitation) = inTransaction {
            val (activity, team) = lockedTeam(user, teamId)
            requireLeader(team, user.id)
            requireEditable(activity, team)
            if (blockService.blocks(user.id, inviteeId)) throw blockService.blockedByMe(user.id, inviteeId)
            if (settingsOf(activity.id).formationOpen(activity, seoulNow())) {
                requireInvitable(activity.id, inviteeId, user.id)
            } else {
                requireConnected(team, user.id, inviteeId)
                requireNotApplied(team.activityId, inviteeId)
            }
            requireNoTeam(team.activityId, inviteeId)
            requireRoom(team)
            if (teamRepository.findPending(teamId, inviteeId) != null) {
                throw ConflictException("이미 초대했습니다", "Already invited: $teamId $inviteeId", "ALREADY_INVITED")
            }
            requireSendable(user.id)
            val invitation = TeamInvitation.create(
                UUID.randomUUID(),
                team,
                InvitationKind.INVITE,
                inviteeId,
                user.id,
                message,
                now(),
            )
            teamRepository.createInvitation(invitation)
            team to invitation
        }
        notifyInvited(team, invitation, user.id)
        return invitationView(invitation, team)
    }

    /**
     * 초대 · 요청에 답한다(수락 · 거절, 답 메시지 300자까지). 초대는 받은 사람이, 합류 요청은 그 팀의 팀장이 답한다. 수락하면 팀원이 된다:
     * 그때도 그 활동의 다른 팀에 들지 않았고, 지원하지 않았고, 팀이 최대 인원이 아니고, 고칠 수 있는 때여야 한다. 차단한 사이가 됐으면 거둬진다.
     * @throws NotFoundException 없거나 답할 수 없는 초대(INVITATION_NOT_FOUND)
     * @throws ConflictException INVITATION_CLOSED, ALREADY_IN_TEAM, ALREADY_APPLIED, TEAM_FULL, TEAM_LOCKED
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    fun answer(user: User, invitationId: TeamInvitationId, accept: Boolean, reply: String?): InvitationView {
        val (team, invitation) = inTransaction {
            val found = teamRepository.findInvitation(invitationId) ?: throw invitationNotFound(invitationId)
            val (activity, team) = lockedTeam(user, found.teamId)
            val current = teamRepository.findInvitationForUpdate(invitationId) ?: throw invitationNotFound(invitationId)
            val answerer = if (current.kind == InvitationKind.INVITE) current.userId else team.leaderId
            if (answerer != user.id) throw invitationNotFound(invitationId)
            current.requirePending()
            val counterpart = if (current.kind == InvitationKind.INVITE) current.senderId else current.userId
            if (counterpart != null && blockService.blockedEitherWay(user.id, counterpart)) {
                teamRepository.updateInvitation(current.cancelled(now()))
                throw ConflictException(
                    "이미 답했거나 거둔 초대입니다",
                    "Invitation between blocked: $invitationId",
                    "INVITATION_CLOSED",
                )
            }
            val answered = current.answer(accept, reply, now())
            if (accept) {
                requireEditable(activity, team)
                requireNoTeam(team.activityId, current.userId)
                val window = settingsOf(activity.id).formationOpen(activity, seoulNow())
                // 활동 안 팀 꾸리기 기간에는 확정된 참가자가 신청은 그대로 둔 채 팀에 든다(계약 "이미 확정된 신청에 팀이 붙을 뿐입니다")
                if (window) {
                    requireConfirmed(
                        team.activityId,
                        current.userId,
                    )
                } else {
                    requireNotApplied(team.activityId, current.userId)
                }
                requireRoom(team)
                teamRepository.update(team.joined(current.userId, now()), now())
                // 지원한 팀에 든 팀원은 같은 팀의 신청을 따른다(계약 "팀원 추가: 모집 마감 전 가능")
                if (team.status == TeamStatus.APPLIED && !window) {
                    val template = participationService.teamApplications(team.activityId, team.id).firstOrNull()
                        ?: throw teamLocked(team.activityId)
                    participationService.joinTeamApplication(current.userId, team.activityId, template)
                }
            }
            teamRepository.updateInvitation(answered)
            team to answered
        }
        return invitationView(invitation, team)
    }

    /**
     * 보낸 초대 · 요청을 거둔다(보낸 사람만, 기다리는 것만).
     * @throws NotFoundException 없거나 내가 보낸 것이 아닐 때(INVITATION_NOT_FOUND)
     * @throws ConflictException 이미 답했을 때(INVITATION_CLOSED)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    fun cancel(user: User, invitationId: TeamInvitationId) {
        inTransaction {
            val current = teamRepository.findInvitationForUpdate(invitationId)?.takeIf { it.senderId == user.id }
                ?: throw invitationNotFound(invitationId)
            current.requirePending()
            teamRepository.updateInvitation(current.cancelled(now()))
        }
    }

    /**
     * 팀으로 지원한다(docs/api/team.md "팀으로 지원하기"). 팀장이 하고, 수락한 팀원이 최소 인원 이상 최대 인원 이하여야 한다. 팀원마다 신청이 생기고
     * 같은 팀에 묶인다(ParticipationService.applyAsTeam). 아직 답하지 않은 초대는 사라진다. 이미 지원한 팀이면 구분 · 답을 바꾼다(모집 마감 전).
     * @throws ConflictException TEAMS_NOT_ACCEPTED, TEAM_SIZE_OUT_OF_RANGE, TEAM_LOCKED, 신청의 409(RECRUITMENT_NOT_OPEN, MEMBER_ALREADY_APPLIED,
     *   FULL, TRACK_FULL, APPLICATION_DECIDED)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class, InvalidInputException::class)
    fun apply(user: User, teamId: TeamId, trackIds: Collection<TrackId>, answers: List<AnswerDraft>?): TeamView {
        val team = inTransaction {
            val (activity, team) = lockedTeam(user, teamId)
            requireLeader(team, user.id)
            if (team.origin != TeamOrigin.PRE_APPLY) throw teamsNotAccepted(team.activityId)
            // 바깥에서 지원하는 활동은 앱으로 지원하지 않고 팀장이 팀의 기록을 남긴다(TeamRecordService)
            if (selfRecorded(activity)) throw notAppJoin(team.activityId)
            val settings = settingsOf(team.activityId)
            if (!settings.acceptsTeams) throw teamsNotAccepted(team.activityId)
            if (!settings.fits(team.members.size)) {
                throw ConflictException(
                    "팀 인원이 ${settings.minMembers}~${settings.maxMembers}명이어야 지원할 수 있습니다",
                    "Team size out of range: $teamId ${team.members.size}",
                    "TEAM_SIZE_OUT_OF_RANGE",
                )
            }
            requireEditable(activity, team)
            participationService.applyAsTeam(user, team.activityId, team.id, team.memberIds, trackIds, answers)
            val at = now()
            teamRepository.findPendingOfTeam(teamId).forEach { teamRepository.updateInvitation(it.cancelled(at)) }
            (team.takeIf { it.appliedAt != null } ?: team.applied(at)).also { teamRepository.update(it, at) }
        }
        return view(team, user)
    }

    /**
     * 팀 지원을 취소한다(팀장, 활동 시작 전까지): 팀원 모두의 신청이 취소되고 팀은 꾸리는 중으로 돌아간다(계약 "팀 지원 취소").
     * @throws ConflictException 지원하지 않은 팀(TEAM_NOT_APPLIED), 활동이 시작함(ACTIVITY_STARTED)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class)
    fun cancelApplication(user: User, teamId: TeamId): TeamView {
        val team = inTransaction {
            val (activity, team) = lockedTeam(user, teamId)
            requireLeader(team, user.id)
            if (team.status != TeamStatus.APPLIED) {
                throw ConflictException("지원한 팀이 아닙니다", "Team not applied: $teamId", "TEAM_NOT_APPLIED")
            }
            if (activity.started(seoulNow())) {
                throw ConflictException("활동이 시작한 뒤에는 팀 지원을 취소할 수 없습니다", "Started: ${activity.id}", "ACTIVITY_STARTED")
            }
            participationService.teamApplications(team.activityId, team.id)
                .forEach { participationService.remove(it.userId, team.activityId) }
            team.applied(null).also { teamRepository.update(it, now()) }
        }
        return view(team, user)
    }

    /**
     * 호스트가 팀 단위로 승인 · 거절한다(계약 "팀의 선발"): 그 팀으로 낸 신청 모두. 운영자이거나 participant.decide.
     * @throws ConflictException 지원한 팀이 아님(TEAM_NOT_APPLIED), 정원(FULL, TRACK_FULL)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class)
    fun decide(user: User, teamId: TeamId, status: ApprovalStatus): List<ApplicantView> {
        val team = teamRepository.find(teamId) ?: throw teamNotFound(teamId)
        authorityService.require(user, Permission.PARTICIPANT_DECIDE, Scope.activity(team.activityId))
        if (status == ApprovalStatus.PENDING) throw InvalidInputException("요청 값이 올바르지 않습니다: status")
        val members = participationService.teamApplications(team.activityId, teamId).map { it.userId }
        if (members.isEmpty()) {
            throw ConflictException("지원한 팀이 아닙니다", "Team not applied: $teamId", "TEAM_NOT_APPLIED")
        }
        return selectionService.decideTeam(user, team.activityId, members, status)
    }

    /**
     * 활동의 팀 목록(호스트: 운영자, participant.view · participant.decide). 지원자 목록의 팀 묶음과 팀 화면에 쓴다.
     * @throws ForbiddenException 호스트가 아닐 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    fun teams(user: User, activityId: ActivityId): List<TeamView> {
        val activity = activityService.get(activityId, user).activity
        // 활동 안 팀 꾸리기 기간에는 확정된 참가자도 팀을 보고 합류를 요청한다(계약 "팀이 없는 참가자는 팀에 합류 요청")
        val participantInWindow =
            settingsOf(activityId).formationOpen(activity, seoulNow()) && confirmed(activityId, user.id)
        if (!isHost(user, activityId) && !participantInWindow) {
            throw ForbiddenException("호스트만 볼 수 있습니다", "Team list by ${user.id}: $activityId")
        }
        return teamRepository.findByActivity(activityId).map { view(it, user) }
    }

    /**
     * 개인 지원을 받아도 되는지(계약 "지원 단계에서는 개인 지원과 팀 지원을 함께 할 수 없습니다"): 팀으로만 받는 활동이면 409 TEAM_ONLY,
     * 그 활동의 지원 전 팀에 들었으면 409 IN_TEAM, 팀으로 지원한 신청이면 409 TEAM_APPLICATION(구분 · 답은 팀장이 팀 지원으로 바꾼다).
     */
    @Throws(ConflictException::class)
    fun requireIndividualApplication(user: User, activityId: ActivityId) {
        val mine = participationService.find(user.id, activityId)?.participation
        if (mine?.teamId != null && mine.application?.status != ApprovalStatus.REJECTED) {
            throw ConflictException(
                "팀으로 지원한 신청은 팀장이 팀 지원으로 바꿉니다",
                "Team application changed alone: $activityId ${user.id}",
                "TEAM_APPLICATION",
            )
        }
        if (!settingsOf(activityId).acceptsIndividuals && mine?.application == null) {
            throw ConflictException("팀으로만 지원받는 활동입니다", "Team only: $activityId", "TEAM_ONLY")
        }
        val team = teamRepository.findByMember(activityId, user.id)
        if (team != null && team.origin == TeamOrigin.PRE_APPLY) {
            throw ConflictException("팀에 든 회원은 팀으로 지원합니다", "In team: $activityId ${user.id}", "IN_TEAM")
        }
    }

    /**
     * 내 활동에서 빼기(신청 취소)가 팀으로 지원한 신청이면 팀에서 나가는 것으로 한다(본인의 신청만 취소되고 팀은 남는다). 팀으로 지원한 신청이 아니면 null.
     * @throws ConflictException 팀장이 넘길 사람 없이 나갈 때(LEADER_MUST_TRANSFER)
     */
    fun cancelMine(user: User, activityId: ActivityId): Unit? {
        val mine = participationService.find(user.id, activityId)?.participation ?: return null
        val teamId = mine.teamId ?: return null
        val team =
            teamRepository.find(teamId)?.takeIf { it.has(user.id) && it.status == TeamStatus.APPLIED } ?: return null
        removeMember(user, team.id, user.id, null)
        // 활동 안 팀 꾸리기 기간이라 신청이 남았으면 여기서 지운다(빼기는 신청 취소다)
        participationService.remove(user.id, activityId)
        return Unit
    }

    // 지원한 팀에서 나갈 때 그 사람의 신청도 취소하는지: 활동 안 팀 꾸리기 기간에는 참가를 유지한 채 팀만 옮긴다(계약)
    private fun leavesApplication(activity: Activity, team: Team): Boolean =
        !settingsOf(team.activityId).formationOpen(activity, seoulNow())

    // 팀원이 나가 최소 인원보다 적어지면 호스트(participant.decide)에게 알린다(계약 "자동으로 취소하지 않습니다. 호스트에게 알리고")
    private fun notifyBelowMin(team: Team) {
        val settings = settingsOf(team.activityId)
        val text = "${team.name} 팀이 최소 인원(${settings.minMembers}명)보다 적어졌어요"
        authorityService.holders(Scope.activity(team.activityId), Permission.PARTICIPANT_DECIDE).forEach {
            notificationService.notify(
                it,
                NotificationDraft(
                    type = NotificationType.TEAM_BELOW_MIN,
                    subject = team.name,
                    message = text,
                    pushTitle = text,
                    pushBody = "지금 ${team.members.size}명이에요",
                    activityId = team.activityId,
                    data = mapOf("teamId" to team.id.toString(), "memberCount" to team.members.size.toString()),
                ),
            )
        }
    }

    /**
     * 신고할 초대 메시지(docs/api/report.md "팀 초대", 계약 "초대 메시지는 신고할 수 있습니다"): 그 초대 · 합류 요청을 받은 쪽(초대는 받은 사람,
     * 합류 요청은 지금 그 팀의 팀장)만 찾는다. 답했거나 거둔 것도 된다. 보낸 사람과 팀 이름, 메시지를 돌려준다.
     * @throws NotFoundException 없거나 내가 받은 것이 아닐 때, 보낸 사람이 탈퇴했을 때(INVITATION_NOT_FOUND)
     * @throws InvalidInputException 메시지가 없을 때
     */
    @Throws(NotFoundException::class, InvalidInputException::class)
    fun reportableMessage(reporterId: UserId, invitationId: TeamInvitationId): ReportableMessage {
        val invitation = teamRepository.findInvitation(invitationId) ?: throw invitationNotFound(invitationId)
        val team = teamRepository.find(invitation.teamId) ?: throw invitationNotFound(invitationId)
        val receiver = if (invitation.kind == InvitationKind.INVITE) invitation.userId else team.leaderId
        if (receiver != reporterId) throw invitationNotFound(invitationId)
        val senderId = invitation.senderId ?: throw invitationNotFound(invitationId)
        val sender = profileService.findProfile(senderId) ?: throw invitationNotFound(invitationId)
        val message =
            invitation.message ?: throw InvalidInputException("신고할 메시지가 없는 초대입니다", "No message: $invitationId")
        return ReportableMessage(senderId, sender.handle, team.name, message)
    }

    // 나에게 온 기다리는 초대(초대 · 내가 팀장인 팀에 온 합류 요청)와 내가 보낸 기다리는 것. 차단한 사이의 것은 빠진다
    fun myInvitations(user: User): MyInvitations {
        val received = teamRepository.findPendingFor(user.id) +
            teamRepository.findByLeader(user.id).flatMap { team ->
                teamRepository.findPendingOfTeam(team.id).filter { it.kind == InvitationKind.JOIN_REQUEST }
            }
        val sent = teamRepository.findPendingSentBy(user.id)
        fun views(list: List<TeamInvitation>) = list.distinctBy { it.id }.mapNotNull { invitation ->
            val counterpart = if (invitation.senderId == user.id) invitation.userId else invitation.senderId
            if (counterpart != null && blockService.blockedEitherWay(user.id, counterpart)) return@mapNotNull null
            teamRepository.find(invitation.teamId)?.let { invitationView(invitation, it) }
        }
        return MyInvitations(views(received).sortedByDescending { it.invitation.createdAt }, views(sent))
    }

    // ---- 아래는 같은 패키지(뒤의 팀 지원 · 활동 안 팀 꾸리기)가 함께 쓰는 판정 ----

    internal fun settingsOf(activityId: ActivityId): TeamSettings =
        teamRepository.findSettings(activityId) ?: TeamSettings.default(activityId)

    // 팀원이 고칠 수 있는 때(계약 "지원한 뒤의 변경", "활동 안에서 팀 꾸리기"): 지원 전 팀은 모집 마감 전, 모든 팀은 활동 안 팀 꾸리기 기간
    internal fun editable(activity: Activity, team: Team): Boolean =
        (team.origin == TeamOrigin.PRE_APPLY && !activity.teamDeadlinePassed(seoulNow())) ||
            settingsOf(activity.id).formationOpen(activity, seoulNow())

    internal fun requireEditable(activity: Activity, team: Team) {
        if (!editable(activity, team)) throw teamLocked(activity.id)
    }

    // 바깥에서 지원하는 활동(수집한 활동, joinMode EXTERNAL)인지: 팀은 기록만 함께 남긴다(계약 "수집한 활동의 팀")
    internal fun selfRecorded(activity: Activity): Boolean = activity.joining.mode == JoinMode.EXTERNAL

    // 그 활동에 지원(대기 · 확정)한 사람인지
    internal fun applied(activityId: ActivityId, userId: UserId): Boolean =
        participationService.find(userId, activityId)?.participation?.application
            ?.takeUnless { it.pendingConfirmation }?.status
            .let { it == ApprovalStatus.PENDING || it == ApprovalStatus.APPROVED }

    // 그 활동의 확정된 참가자(앱 참여 신청이 승인됨)인지
    internal fun confirmed(activityId: ActivityId, userId: UserId): Boolean =
        participationService.find(userId, activityId)?.participation?.application?.status == ApprovalStatus.APPROVED

    internal fun requireConfirmed(activityId: ActivityId, userId: UserId) {
        if (!confirmed(activityId, userId)) {
            throw ConflictException("확정된 참가자가 아닙니다", "Not confirmed: $activityId $userId", "NOT_PARTICIPANT")
        }
    }

    // 활동 안 팀 꾸리기의 초대 조건(계약 "같은 활동의 확정된 참가자면 누구나 초대할 수 있습니다"): 확정된 참가자이고 "초대 받지 않기"를 켜지 않았고
    // 나를 차단하지 않았다. 뒤 둘은 같은 409 CANNOT_INVITE다(차단 사실을 드러내지 않는다)
    internal fun requireInvitable(activityId: ActivityId, userId: UserId, senderId: UserId) {
        requireConfirmed(activityId, userId)
        if (userId in teamRepository.findOptedOut(activityId) || blockService.blocks(userId, senderId)) {
            throw ConflictException("초대를 받지 않는 참가자입니다", "Cannot invite: $activityId $userId", "CANNOT_INVITE")
        }
    }

    private fun requireNotApplied(activityId: ActivityId, userId: UserId) {
        if (applied(activityId, userId)) {
            throw ConflictException("이미 지원한 회원입니다", "Already applied: $activityId $userId", "ALREADY_APPLIED")
        }
    }

    internal fun requireNoTeam(activityId: ActivityId, userId: UserId) {
        if (teamRepository.findByMember(activityId, userId) != null) throw alreadyInTeam(activityId, userId)
    }

    internal fun requireRoom(team: Team) {
        // 인원을 정하지 않은 팀(수집한 활동의 팀)도 팀 인원 한도(50)까지다
        val max = settingsOf(team.activityId).maxMembers ?: TeamSettings.MAX_MEMBERS
        if (team.members.size >= max) {
            throw ConflictException("팀이 최대 인원입니다", "Team full: ${team.id}", "TEAM_FULL")
        }
    }

    internal fun requireSendable(userId: UserId) {
        if (teamRepository.countPendingSentBy(userId) >= TeamInvitation.MAX_PENDING_PER_SENDER) {
            throw ConflictException(
                "답을 기다리는 초대는 ${TeamInvitation.MAX_PENDING_PER_SENDER}건까지입니다",
                "Too many pending invitations: $userId",
                "TOO_MANY_INVITATIONS",
            )
        }
    }

    // 지원 전 팀의 초대 조건(계약 "서로 연락처가 공개된 회원만"): 서로 명함을 건넨(거두지 않은) 사이이거나 같은 활동의 참가자 목록에서 서로 켠 사이.
    // 나를 차단한 사람도 이 조건에 걸리지 않은 것으로 본다(차단 사실을 드러내지 않는다)
    private fun requireConnected(team: Team, userId: UserId, inviteeId: UserId) {
        if (team.origin != TeamOrigin.PRE_APPLY) return
        val connected = !blockService.blocks(inviteeId, userId) && (
            (
                cardGrantService.between(userId, inviteeId)?.revoked == false &&
                    cardGrantService.between(inviteeId, userId)?.revoked == false
                ) ||
                contactShareService.sharingTogether(userId, inviteeId)
            )
        if (!connected) {
            throw ConflictException(
                "서로 연락처를 나눈 회원만 초대할 수 있습니다",
                "Not connected: $userId $inviteeId",
                "NOT_CONNECTED",
            )
        }
    }

    internal fun requireLeader(team: Team, userId: UserId) {
        if (!team.isLeader(userId)) {
            throw ForbiddenException("팀장만 할 수 있습니다", "Not team leader: ${team.id} $userId", "NOT_TEAM_LEADER")
        }
    }

    // 활동 행을 key share로 잡고 팀 행을 잠근다(활동 → 팀 순서). 팀원이 아니고 호스트도 아니면 없는 팀과 같다
    internal fun lockedTeam(user: User, teamId: TeamId): Pair<Activity, Team> {
        val activityId = teamRepository.find(teamId)?.activityId ?: throw teamNotFound(teamId)
        val activity = activityService.lockForRecord(activityId)
        val team = teamRepository.findForUpdate(teamId) ?: throw teamNotFound(teamId)
        if (!team.has(user.id) && teamRepository.findPending(teamId, user.id) == null && !isHost(user, activityId)) {
            throw teamNotFound(teamId)
        }
        return activity to team
    }

    internal fun isHost(user: User, activityId: ActivityId): Boolean {
        val scope = Scope.activity(activityId)
        return listOf(Permission.PARTICIPANT_VIEW, Permission.PARTICIPANT_DECIDE).any {
            authorityService.allows(user, it, scope)
        }
    }

    internal fun view(team: Team, viewer: User): TeamView {
        // 지원 전 팀은 팀원끼리 서로의 연락처를 본다(계약 "지원 전에 꾸린 팀은 ... 팀 화면에서 서로의 연락처를 봅니다"). 활동 안 · 호스트의 팀과
        // 호스트 · 초대받은 사람에게는 싣지 않는다
        val seesContacts = team.origin == TeamOrigin.PRE_APPLY && team.has(viewer.id)
        val members = team.members.mapNotNull { member ->
            profileService.findProfile(member.userId)?.let {
                TeamMemberView(
                    member,
                    it.handle,
                    it.name,
                    uploadService.publicUrl(it.imageKey),
                    team.isLeader(member.userId),
                    contacts = cardGrantService.takeIf { seesContacts && member.userId != viewer.id }
                        ?.contactsSeenBy(member.userId, viewer.id),
                )
            }
        }
        val seesInvitations = team.has(viewer.id) || isHost(viewer, team.activityId)
        val pending = if (seesInvitations) {
            teamRepository.findPendingOfTeam(team.id).map { invitationView(it, team) }
        } else {
            emptyList()
        }
        val activity = activityService.find(listOf(team.activityId), seoulNow())[team.activityId]?.activity
        val settings = settingsOf(team.activityId)
        return TeamView(
            team = team,
            members = members,
            invitations = pending,
            minMembers = settings.minMembers,
            maxMembers = settings.maxMembers,
            editable = activity != null && editable(activity, team),
            selfRecorded = activity != null && selfRecorded(activity),
            sizeWarning = when {
                settings.minMembers == null -> null
                team.members.size < settings.minMembers -> TeamSizeWarning.BELOW_MIN
                team.members.size > settings.maxMembers!! -> TeamSizeWarning.ABOVE_MAX
                else -> null
            },
        )
    }

    internal fun invitationView(invitation: TeamInvitation, team: Team): InvitationView {
        fun person(userId: UserId?) = userId?.let { profileService.findProfile(it) }?.let {
            TeamPerson(it.userId, it.handle, it.name, uploadService.publicUrl(it.imageKey))
        }
        return InvitationView(invitation, team, person(invitation.userId), person(invitation.senderId))
    }

    internal fun notifyInvited(team: Team, invitation: TeamInvitation, senderId: UserId) {
        val sender = profileService.findProfile(senderId) ?: return
        val text = "${sender.name}님이 ${team.name} 팀에 초대했어요"
        notificationService.notify(
            invitation.userId,
            NotificationDraft(
                type = NotificationType.TEAM_INVITED,
                subject = sender.name,
                message = text,
                pushTitle = text,
                pushBody = invitation.message ?: "초대를 확인해 보세요",
                activityId = team.activityId,
                iconUrl = uploadService.publicUrl(sender.imageKey),
                data = mapOf("teamId" to team.id.toString(), "invitationId" to invitation.id.toString()),
            ),
        )
    }

    internal fun <T> inTransaction(block: () -> T): T = transactionTemplate.execute { block() } as T

    internal fun now(): OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC)

    internal fun seoulNow(): LocalDateTime = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)

    internal fun teamNotFound(teamId: TeamId?) =
        NotFoundException("팀을 찾을 수 없습니다", "Team not found: $teamId", "TEAM_NOT_FOUND")

    private fun memberNotFound(teamId: TeamId, userId: UserId) =
        NotFoundException("팀원이 아닙니다", "Team member not found: $teamId $userId", "TEAM_MEMBER_NOT_FOUND")

    private fun invitationNotFound(id: TeamInvitationId) =
        NotFoundException("초대를 찾을 수 없습니다", "Invitation not found: $id", "INVITATION_NOT_FOUND")

    internal fun teamLocked(activityId: ActivityId) =
        ConflictException("지금은 팀을 고칠 수 없습니다", "Team locked: $activityId", "TEAM_LOCKED")

    private fun teamsNotAccepted(activityId: ActivityId) =
        ConflictException("팀으로 지원받지 않는 활동입니다", "Teams not accepted: $activityId", "TEAMS_NOT_ACCEPTED")

    private fun teamApplied(teamId: TeamId) =
        ConflictException("지원한 팀은 지원을 먼저 취소해야 합니다", "Team applied: $teamId", "TEAM_APPLIED")

    internal fun alreadyInTeam(activityId: ActivityId, userId: UserId) =
        ConflictException("이미 이 활동의 팀에 들었습니다", "Already in team: $activityId $userId", "ALREADY_IN_TEAM")

    internal fun notAppJoin(activityId: ActivityId) =
        ConflictException("앱에서 신청받는 활동이 아닙니다", "Team on external activity: $activityId", "NOT_APP_JOIN")

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}

// 팀 설정 본문
data class TeamSettingsDraft(
    val applyMode: TeamApplyMode,
    val minMembers: Int?,
    val maxMembers: Int?,
    val inActivity: Boolean,
    val formation: MomentRange,
)

// 팀 설정과 활동 안 팀 꾸리기 기간(비운 쪽을 활동 기간으로 채운 것), 지금 그 기간인지
data class TeamSettingsView(val settings: TeamSettings, val formationPeriod: MomentRange, val formationOpen: Boolean)

data class TeamPerson(val userId: UserId, val handle: String, val name: String, val imageUrl: String?)

data class TeamMemberView(
    val member: io.wid.dearby.domain.team.TeamMember,
    val handle: String,
    val name: String,
    val imageUrl: String?,
    val leader: Boolean,
    val contacts: SeenContacts? = null, // 보는 사람에게 보이는 그 팀원의 연락처(지원 전 팀의 다른 팀원만, 그 밖은 null)
)

// 팀 하나: 팀, 팀원(탈퇴한 사람은 빠진다), 기다리는 초대 · 요청(팀원 · 호스트에게만), 인원 범위, 지금 팀원이 고칠 수 있는지
data class TeamView(
    val team: Team,
    val members: List<TeamMemberView>,
    val invitations: List<InvitationView>,
    val minMembers: Int?,
    val maxMembers: Int?,
    val editable: Boolean,
    val sizeWarning: TeamSizeWarning? = null,
    val selfRecorded: Boolean = false, // 바깥에서 지원하는 활동의 팀: 팀장이 팀의 기록(지원함 · 단계 결과)을 남긴다
)

// 팀원 수가 인원 범위 밖(계약 "팀 인원의 최소와 최대를 벗어나게 배정하면 알려 주되 막지는 않습니다")
enum class TeamSizeWarning { BELOW_MIN, ABOVE_MAX }

// 초대 · 요청 하나와 그 팀, 팀원이 될 사람, 보낸 사람
data class InvitationView(
    val invitation: TeamInvitation,
    val team: Team,
    val user: TeamPerson?,
    val sender: TeamPerson?,
)

// 신고할 초대 메시지: 보낸 사람(id · 지금 핸들), 팀 이름, 메시지
data class ReportableMessage(val senderId: UserId, val senderHandle: String, val teamName: String, val message: String)

data class MyInvitations(val received: List<InvitationView>, val sent: List<InvitationView>)
