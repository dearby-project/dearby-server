package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.TeamInvitationsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.TeamsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TEAM_SETTINGS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.TEAMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.TEAM_INVITATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.TEAM_MEMBERS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.TEAM_OPT_OUTS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.team.required.TeamRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.team.InvitationKind
import io.wid.dearby.domain.team.InvitationStatus
import io.wid.dearby.domain.team.Team
import io.wid.dearby.domain.team.TeamApplyMode
import io.wid.dearby.domain.team.TeamId
import io.wid.dearby.domain.team.TeamInvitation
import io.wid.dearby.domain.team.TeamInvitationId
import io.wid.dearby.domain.team.TeamMember
import io.wid.dearby.domain.team.TeamOrigin
import io.wid.dearby.domain.team.TeamSettings
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL.select
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 팀(docs/api/team.md "저장"). 팀원은 탈퇴하지 않은 사람만 읽는다(탈퇴한 사람의 행은 계정 행이 지워질 때 함께 지워진다)
@Repository
@Suppress("TooManyFunctions") // 포트의 함수마다 하나다
class JooqTeamRepository(private val dslContext: DSLContext) : TeamRepository {

    override fun findSettings(activityId: ActivityId): TeamSettings? = dslContext.selectFrom(
        ACTIVITY_TEAM_SETTINGS,
    ).where(ACTIVITY_TEAM_SETTINGS.ACTIVITY_ID.eq(activityId)).fetchOne {
        TeamSettings(
            activityId = it.activityId!!,
            applyMode = TeamApplyMode.valueOf(it.applyMode!!),
            minMembers = it.minMembers,
            maxMembers = it.maxMembers,
            inActivity = it.inActivity!!,
            formation = MomentRange(
                it.formationFromDate?.let { date -> Moment(date, it.formationFromTime) },
                it.formationToDate?.let { date -> Moment(date, it.formationToTime) },
            ),
        )
    }

    override fun saveSettings(settings: TeamSettings, by: UserId, at: OffsetDateTime) {
        val values = mapOf(
            ACTIVITY_TEAM_SETTINGS.APPLY_MODE to settings.applyMode.name,
            ACTIVITY_TEAM_SETTINGS.MIN_MEMBERS to settings.minMembers,
            ACTIVITY_TEAM_SETTINGS.MAX_MEMBERS to settings.maxMembers,
            ACTIVITY_TEAM_SETTINGS.IN_ACTIVITY to settings.inActivity,
            ACTIVITY_TEAM_SETTINGS.FORMATION_FROM_DATE to settings.formation.from?.date,
            ACTIVITY_TEAM_SETTINGS.FORMATION_FROM_TIME to settings.formation.from?.time,
            ACTIVITY_TEAM_SETTINGS.FORMATION_TO_DATE to settings.formation.to?.date,
            ACTIVITY_TEAM_SETTINGS.FORMATION_TO_TIME to settings.formation.to?.time,
            ACTIVITY_TEAM_SETTINGS.UPDATED_BY to by,
            ACTIVITY_TEAM_SETTINGS.UPDATED_AT to at,
        )
        dslContext.insertInto(ACTIVITY_TEAM_SETTINGS)
            .set(ACTIVITY_TEAM_SETTINGS.ACTIVITY_ID, settings.activityId)
            .set(values)
            .onConflict(ACTIVITY_TEAM_SETTINGS.ACTIVITY_ID)
            .doUpdate()
            .set(values)
            .execute()
    }

    override fun find(teamId: TeamId): Team? = teams(TEAMS.ID.eq(teamId), forUpdate = false).singleOrNull()

    override fun findForUpdate(teamId: TeamId): Team? = teams(TEAMS.ID.eq(teamId), forUpdate = true).singleOrNull()

    override fun findByMember(activityId: ActivityId, userId: UserId): Team? = teams(
        TEAMS.ID.`in`(
            select(TEAM_MEMBERS.TEAM_ID).from(TEAM_MEMBERS)
                .where(TEAM_MEMBERS.ACTIVITY_ID.eq(activityId), TEAM_MEMBERS.USER_ID.eq(userId)),
        ),
        forUpdate = false,
    ).singleOrNull()

    override fun findByLeader(userId: UserId): List<Team> = teams(TEAMS.LEADER_ID.eq(userId), forUpdate = false)

    override fun findByActivity(activityId: ActivityId): List<Team> =
        teams(TEAMS.ACTIVITY_ID.eq(activityId), forUpdate = false)

    override fun create(team: Team, at: OffsetDateTime) {
        dslContext.insertInto(TEAMS)
            .set(TEAMS.ID, team.id)
            .set(TEAMS.ACTIVITY_ID, team.activityId)
            .set(TEAMS.ORIGIN, team.origin.name)
            .set(TEAMS.CREATED_AT, team.createdAt)
            .set(values(team, at))
            .execute()
        insertMembers(team, team.members)
    }

    override fun update(team: Team, at: OffsetDateTime) {
        dslContext.update(TEAMS).set(values(team, at)).where(TEAMS.ID.eq(team.id)).execute()
        val current = dslContext.select(TEAM_MEMBERS.USER_ID).from(TEAM_MEMBERS)
            .where(TEAM_MEMBERS.TEAM_ID.eq(team.id))
            .fetchSet(TEAM_MEMBERS.USER_ID)
        dslContext.deleteFrom(TEAM_MEMBERS)
            .where(TEAM_MEMBERS.TEAM_ID.eq(team.id), TEAM_MEMBERS.USER_ID.notIn(team.memberIds))
            .execute()
        insertMembers(team, team.members.filter { it.userId !in current })
    }

    private fun insertMembers(team: Team, members: List<TeamMember>) {
        members.forEach { member ->
            try {
                dslContext.insertInto(TEAM_MEMBERS)
                    .set(TEAM_MEMBERS.TEAM_ID, team.id)
                    .set(TEAM_MEMBERS.ACTIVITY_ID, team.activityId)
                    .set(TEAM_MEMBERS.USER_ID, member.userId)
                    .set(TEAM_MEMBERS.JOINED_AT, member.joinedAt)
                    .execute()
            } catch (e: DataIntegrityViolationException) {
                if (constraintOf(e) != MEMBER_KEY) throw e
                throw ConflictException(
                    "이미 이 활동의 팀에 들었습니다",
                    "Already in team: ${team.activityId} ${member.userId}",
                    "ALREADY_IN_TEAM",
                )
            }
        }
    }

    private fun values(team: Team, at: OffsetDateTime) = mapOf(
        TEAMS.NAME to team.name,
        TEAMS.INTRO to team.intro,
        TEAMS.LEADER_ID to team.leaderId,
        TEAMS.APPLIED_AT to team.appliedAt,
        TEAMS.UPDATED_AT to at,
    )

    override fun delete(teamId: TeamId) {
        dslContext.deleteFrom(TEAMS).where(TEAMS.ID.eq(teamId)).execute()
    }

    override fun createInvitation(invitation: TeamInvitation) {
        dslContext.insertInto(TEAM_INVITATIONS)
            .set(TEAM_INVITATIONS.ID, invitation.id)
            .set(TEAM_INVITATIONS.TEAM_ID, invitation.teamId)
            .set(TEAM_INVITATIONS.ACTIVITY_ID, invitation.activityId)
            .set(TEAM_INVITATIONS.KIND, invitation.kind.name)
            .set(TEAM_INVITATIONS.USER_ID, invitation.userId)
            .set(TEAM_INVITATIONS.SENDER_ID, invitation.senderId)
            .set(TEAM_INVITATIONS.MESSAGE, invitation.message)
            .set(TEAM_INVITATIONS.STATUS, invitation.status.name)
            .set(TEAM_INVITATIONS.CREATED_AT, invitation.createdAt)
            .execute()
    }

    override fun updateInvitation(invitation: TeamInvitation) {
        dslContext.update(TEAM_INVITATIONS)
            .set(TEAM_INVITATIONS.STATUS, invitation.status.name)
            .set(TEAM_INVITATIONS.REPLY, invitation.reply)
            .set(TEAM_INVITATIONS.ANSWERED_AT, invitation.answeredAt)
            .where(TEAM_INVITATIONS.ID.eq(invitation.id))
            .execute()
    }

    override fun findInvitation(id: TeamInvitationId): TeamInvitation? =
        dslContext.selectFrom(TEAM_INVITATIONS).where(TEAM_INVITATIONS.ID.eq(id)).fetchOne { it.toInvitation() }

    override fun findInvitationForUpdate(id: TeamInvitationId): TeamInvitation? =
        dslContext.selectFrom(TEAM_INVITATIONS).where(TEAM_INVITATIONS.ID.eq(id)).forUpdate().fetchOne {
            it.toInvitation()
        }

    override fun findPendingOfTeam(teamId: TeamId): List<TeamInvitation> = pending(TEAM_INVITATIONS.TEAM_ID.eq(teamId))

    override fun findPendingFor(userId: UserId): List<TeamInvitation> =
        pending(TEAM_INVITATIONS.USER_ID.eq(userId).and(TEAM_INVITATIONS.KIND.eq(InvitationKind.INVITE.name)))

    override fun findPendingSentBy(userId: UserId): List<TeamInvitation> =
        pending(TEAM_INVITATIONS.SENDER_ID.eq(userId))

    override fun findPending(teamId: TeamId, userId: UserId): TeamInvitation? =
        pending(TEAM_INVITATIONS.TEAM_ID.eq(teamId).and(TEAM_INVITATIONS.USER_ID.eq(userId))).singleOrNull()

    override fun countPendingSentBy(userId: UserId): Int = dslContext.fetchCount(
        TEAM_INVITATIONS,
        TEAM_INVITATIONS.SENDER_ID.eq(userId).and(TEAM_INVITATIONS.STATUS.eq(InvitationStatus.PENDING.name)),
    )

    override fun optOut(userId: UserId, activityId: ActivityId, at: OffsetDateTime): Boolean = try {
        dslContext.insertInto(TEAM_OPT_OUTS)
            .set(TEAM_OPT_OUTS.USER_ID, userId)
            .set(TEAM_OPT_OUTS.ACTIVITY_ID, activityId)
            .set(TEAM_OPT_OUTS.CREATED_AT, at)
            .onConflictDoNothing()
            .execute()
        true
    } catch (e: DataIntegrityViolationException) {
        if (constraintOf(e) != OPT_OUT_KEY) throw e
        false
    }

    override fun optIn(userId: UserId, activityId: ActivityId) {
        dslContext.deleteFrom(TEAM_OPT_OUTS)
            .where(TEAM_OPT_OUTS.USER_ID.eq(userId), TEAM_OPT_OUTS.ACTIVITY_ID.eq(activityId))
            .execute()
    }

    override fun findOptedOut(activityId: ActivityId): Set<UserId> = dslContext.select(TEAM_OPT_OUTS.USER_ID)
        .from(TEAM_OPT_OUTS)
        .where(TEAM_OPT_OUTS.ACTIVITY_ID.eq(activityId))
        .fetchSet(TEAM_OPT_OUTS.USER_ID)
        .filterNotNull()
        .toSet()

    private fun pending(condition: Condition): List<TeamInvitation> = dslContext.selectFrom(TEAM_INVITATIONS)
        .where(condition, TEAM_INVITATIONS.STATUS.eq(InvitationStatus.PENDING.name))
        .orderBy(TEAM_INVITATIONS.CREATED_AT, TEAM_INVITATIONS.ID)
        .fetch { it.toInvitation() }

    // 팀과 팀원(탈퇴하지 않은 사람, 들어온 순)
    private fun teams(condition: Condition, forUpdate: Boolean): List<Team> {
        val query = dslContext.selectFrom(TEAMS).where(condition).orderBy(TEAMS.CREATED_AT, TEAMS.ID)
        val records = if (forUpdate) query.forUpdate().fetch() else query.fetch()
        if (records.isEmpty()) return emptyList()
        val members = dslContext.select(TEAM_MEMBERS.TEAM_ID, TEAM_MEMBERS.USER_ID, TEAM_MEMBERS.JOINED_AT)
            .from(TEAM_MEMBERS)
            .join(USERS).on(USERS.ID.eq(TEAM_MEMBERS.USER_ID))
            .where(TEAM_MEMBERS.TEAM_ID.`in`(records.map { it.id }), USERS.DELETED_AT.isNull)
            .orderBy(TEAM_MEMBERS.JOINED_AT, TEAM_MEMBERS.USER_ID)
            .fetchGroups({ it.value1()!! }, { TeamMember(it.value2()!!, it.value3()!!.utc()) })
        return records.map { it.toTeam(members[it.id].orEmpty()) }
    }

    private fun TeamsRecord.toTeam(members: List<TeamMember>) = Team(
        id = id!!,
        activityId = activityId!!,
        name = name!!,
        intro = intro,
        // 팀장이 탈퇴했으면 팀원에서 빠지므로 팀장도 없는 것으로 읽는다
        leaderId = leaderId?.takeIf { leader -> members.any { it.userId == leader } },
        origin = TeamOrigin.valueOf(origin!!),
        members = members,
        appliedAt = appliedAt?.utc(),
        createdAt = createdAt!!.utc(),
    )

    private fun TeamInvitationsRecord.toInvitation() = TeamInvitation(
        id = id!!,
        teamId = teamId!!,
        activityId = activityId!!,
        kind = InvitationKind.valueOf(kind!!),
        userId = userId!!,
        senderId = senderId,
        message = message,
        reply = reply,
        status = InvitationStatus.valueOf(status!!),
        createdAt = createdAt!!.utc(),
        answeredAt = answeredAt?.utc(),
    )

    private fun OffsetDateTime.utc() = withOffsetSameInstant(ZoneOffset.UTC)

    private companion object {
        const val MEMBER_KEY = "team_members_activity_id_user_id_key"
        const val OPT_OUT_KEY = "team_opt_outs_user_id_activity_id_fkey"
    }
}
