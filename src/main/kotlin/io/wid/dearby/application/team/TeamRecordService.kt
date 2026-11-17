package io.wid.dearby.application.team

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.participation.ParticipationView
import io.wid.dearby.application.team.required.TeamRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.StatusOptionId
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.participation.SaveType
import io.wid.dearby.domain.team.Team
import io.wid.dearby.domain.team.TeamId
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service

/**
 * 수집한 활동의 팀 기록(docs/api/team.md "수집한 활동의 팀", 계약 02 "### 수집한 활동의 팀"): 바깥에서 지원하는 활동(joinMode EXTERNAL)의 팀은
 * 팀장이 지원함 · 단계 결과(합격 · 불합격)를 팀의 기록으로 남기고, 그것을 지금 팀원 모두의 본인 기록에 똑같이 남긴다. 팀원은 그 뒤 자기 기록을
 * 내 활동 · 단계 기록 API로 따로 고친다(사본이라 팀장의 다음 기록 전까지 그대로다).
 * 팀장 것을 먼저 남기고(오류는 그대로 돌려준다) 팀원마다 따로 트랜잭션으로 남긴다: 한 팀원에게 남길 수 없으면(지원함이 아님 · 그 일정이 그 사람의
 * 구분에 없음 · 담지 않음) 그 사람만 건너뛰고 skippedUserIds로 알린다.
 */
@Service
class TeamRecordService(
    private val teamService: TeamService,
    private val teamRepository: TeamRepository,
    private val participationService: ParticipationService,
    private val activityService: ActivityService,
) {

    /**
     * 팀장이 팀의 "지원함"을 남긴다: 팀원 모두의 기록을 지원함과 팀장이 고른 구분으로 담는다(없으면 만든다. 찜이었으면 지원함으로 바꾼다).
     * @throws ForbiddenException 팀장이 아닐 때(NOT_TEAM_LEADER)
     * @throws ConflictException 앱에서 신청받는 활동(APP_JOIN_ACTIVITY)
     * @throws InvalidInputException 그 활동의 항목이 아닌 trackIds
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class, InvalidInputException::class)
    fun apply(user: User, teamId: TeamId, trackIds: Collection<TrackId>): TeamRecordResult {
        val team = leaderTeam(user, teamId)
        val mine = participationService.save(user.id, team.activityId, SaveType.APPLIED, trackIds)
        return forMembers(user, team, mine) {
            participationService.save(it, team.activityId, SaveType.APPLIED, trackIds)
        }
    }

    /**
     * 팀장이 팀의 단계 결과를 남긴다(그 일정의 상태 선택지 하나, 내 단계 기록과 같은 규칙). 지원함으로 담은 팀원에게만 남는다.
     * @throws ConflictException 팀장의 기록이 지원함이 아님(NOT_APPLIED), 그 일정이 팀장의 구분에 없음(STAGE_NOT_IN_MY_SCHEDULES)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class, InvalidInputException::class)
    fun record(user: User, teamId: TeamId, scheduleId: ScheduleId, statusOptionId: StatusOptionId): TeamRecordResult {
        val team = leaderTeam(user, teamId)
        requireSchedule(team, scheduleId)
        val mine = participationService.record(user.id, scheduleId, statusOptionId)
        return forMembers(user, team, mine) { participationService.record(it, scheduleId, statusOptionId) }
    }

    /**
     * 팀장이 팀의 단계 결과를 지운다(대기로 되돌리기). 그 활동을 담은 팀원의 그 일정 기록을 지운다.
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class)
    fun clearRecord(user: User, teamId: TeamId, scheduleId: ScheduleId): TeamRecordResult {
        val team = leaderTeam(user, teamId)
        requireSchedule(team, scheduleId)
        val mine = participationService.clearRecord(user.id, scheduleId)
        return forMembers(user, team, mine) { participationService.clearRecord(it, scheduleId) }
    }

    // 팀장만, 바깥에서 지원하는 활동의 팀만
    private fun leaderTeam(user: User, teamId: TeamId): Team {
        val team = teamRepository.find(teamId)?.takeIf { it.has(user.id) } ?: throw teamService.teamNotFound(teamId)
        teamService.requireLeader(team, user.id)
        val activity = activityService.find(listOf(team.activityId), teamService.seoulNow())[team.activityId]?.activity
            ?: throw teamService.teamNotFound(teamId)
        if (!teamService.selfRecorded(activity)) {
            throw ConflictException(
                "앱에서 신청받는 활동은 팀으로 지원합니다",
                "Team record on app join: ${team.activityId}",
                "APP_JOIN_ACTIVITY",
            )
        }
        return team
    }

    // 팀장을 뺀 지금 팀원마다 따로 남긴다(한 사람의 실패가 다른 사람을 되돌리지 않게 각자의 트랜잭션). 남길 수 없는 사람은 건너뛴다
    @Suppress("SwallowedException") // 건너뛴 사람은 skippedUserIds로 알린다
    private fun forMembers(
        user: User,
        team: Team,
        mine: ParticipationView,
        write: (UserId) -> ParticipationView,
    ): TeamRecordResult {
        val applied = mutableListOf(user.id)
        val skipped = mutableListOf<UserId>()
        team.memberIds.filter { it != user.id }.forEach {
            try {
                write(it)
                applied += it
            } catch (e: ConflictException) {
                skipped += it
            } catch (e: NotFoundException) {
                skipped += it
            } catch (e: InvalidInputException) {
                skipped += it
            }
        }
        return TeamRecordResult(mine, applied, skipped)
    }

    // 그 팀의 활동 일정만(다른 활동의 일정으로 팀장의 기록을 남기지 않게 먼저 본다)
    private fun requireSchedule(team: Team, scheduleId: ScheduleId) {
        if (activityService.findIdBySchedule(scheduleId) != team.activityId) throw scheduleNotInActivity(scheduleId)
    }

    private fun scheduleNotInActivity(scheduleId: ScheduleId) =
        NotFoundException("일정을 찾을 수 없습니다", "Schedule not in team activity: $scheduleId")
}

// 팀 기록의 결과: 팀장 자신의 내 활동(바뀐 것), 남긴 사람(팀장 포함), 남길 수 없어 건너뛴 팀원
data class TeamRecordResult(
    val mine: ParticipationView,
    val appliedUserIds: List<UserId>,
    val skippedUserIds: List<UserId>,
)
