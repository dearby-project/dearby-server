package io.wid.dearby.application.team.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.team.Team
import io.wid.dearby.domain.team.TeamId
import io.wid.dearby.domain.team.TeamInvitation
import io.wid.dearby.domain.team.TeamInvitationId
import io.wid.dearby.domain.team.TeamSettings
import java.time.OffsetDateTime

// 팀 저장소(activity_team_settings, teams, team_members, team_invitations). 구현은 adaptor/persistence
@Suppress("TooManyFunctions") // 함수 하나가 쿼리 하나다
interface TeamRepository {

    fun findSettings(activityId: ActivityId): TeamSettings?

    fun saveSettings(settings: TeamSettings, by: UserId, at: OffsetDateTime)

    fun find(teamId: TeamId): Team?

    // 팀 행을 잠그고 읽는다(팀원 수 · 팀장을 보는 쓰기끼리 차례를 정한다)
    fun findForUpdate(teamId: TeamId): Team?

    // 그 활동에서 그 회원이 든 팀
    fun findByMember(activityId: ActivityId, userId: UserId): Team?

    // 그 회원이 팀장인 팀 전부
    fun findByLeader(userId: UserId): List<Team>

    // 그 활동의 팀 전부(만든 순)
    fun findByActivity(activityId: ActivityId): List<Team>

    /**
     * 팀을 넣는다(팀원 포함).
     * @throws io.wid.dearby.domain.ConflictException 팀원 가운데 그 활동의 다른 팀에 든 사람이 있을 때(ALREADY_IN_TEAM)
     */
    fun create(team: Team, at: OffsetDateTime)

    /**
     * 팀의 값과 팀원을 저장한다(빠진 팀원은 지우고 새 팀원은 넣는다).
     * @throws io.wid.dearby.domain.ConflictException 새 팀원이 그 활동의 다른 팀에 들었을 때(ALREADY_IN_TEAM)
     */
    fun update(team: Team, at: OffsetDateTime)

    // 팀을 지운다(팀원 · 초대도 함께)
    fun delete(teamId: TeamId)

    fun createInvitation(invitation: TeamInvitation)

    fun updateInvitation(invitation: TeamInvitation)

    fun findInvitation(id: TeamInvitationId): TeamInvitation?

    fun findInvitationForUpdate(id: TeamInvitationId): TeamInvitation?

    // 그 팀의 기다리는 초대 · 요청(보낸 순)
    fun findPendingOfTeam(teamId: TeamId): List<TeamInvitation>

    // 나에게 온 기다리는 초대(kind INVITE, user가 나)와 내가 보낸 기다리는 초대 · 요청
    fun findPendingFor(userId: UserId): List<TeamInvitation>

    fun findPendingSentBy(userId: UserId): List<TeamInvitation>

    // 그 팀과 그 사람 사이의 기다리는 초대 · 요청
    fun findPending(teamId: TeamId, userId: UserId): TeamInvitation?

    // 그 사람이 보낸 기다리는 초대 · 요청 수
    fun countPendingSentBy(userId: UserId): Int

    // "초대 받지 않기"를 켠다(참가 기록이 없으면 false) · 끈다
    fun optOut(userId: UserId, activityId: ActivityId, at: OffsetDateTime): Boolean

    fun optIn(userId: UserId, activityId: ActivityId)

    // 그 활동에서 "초대 받지 않기"를 켠 사람
    fun findOptedOut(activityId: ActivityId): Set<UserId>
}
