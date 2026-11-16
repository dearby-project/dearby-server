package io.wid.dearby.domain.team

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.RecruitmentStatus
import java.time.LocalDateTime
import java.time.LocalTime

// 지원 방식(계약 02 "지원 방식"). DB(activity_team_settings.apply_mode)·JSON에 이름 그대로 쓴다
enum class TeamApplyMode {
    INDIVIDUAL, // 개인(기본값): 한 사람씩 지원
    TEAM, // 팀으로만 지원
    EITHER, // 개인 또는 팀
}

/**
 * 활동의 팀 설정(docs/api/team.md "팀 설정"): 지원 방식, 팀 인원의 최소 · 최대(팀을 받거나 활동 안 팀 꾸리기를 켜면 꼭 둔다),
 * 활동 안 팀 꾸리기와 그 기간(formation. 비운 쪽은 활동 기간의 그 끝). 활동 본문(PUT)과 따로 바꾼다.
 */
data class TeamSettings(
    val activityId: ActivityId,
    val applyMode: TeamApplyMode,
    val minMembers: Int?,
    val maxMembers: Int?,
    val inActivity: Boolean,
    val formation: MomentRange,
) {
    init {
        valid((minMembers == null) == (maxMembers == null), "minMembers")
        valid(minMembers == null || minMembers in 1..MAX_MEMBERS, "minMembers")
        valid(maxMembers == null || maxMembers in (minMembers ?: 1)..MAX_MEMBERS, "maxMembers")
        valid((applyMode == TeamApplyMode.INDIVIDUAL && !inActivity) || minMembers != null, "minMembers")
        valid(!formation.endsBeforeStart(), "formation")
    }

    val acceptsTeams: Boolean get() = applyMode != TeamApplyMode.INDIVIDUAL
    val acceptsIndividuals: Boolean get() = applyMode != TeamApplyMode.TEAM

    // 활동 안 팀 꾸리기 기간(비운 쪽은 활동 기간의 그 끝)
    fun formationPeriod(activity: Activity) = MomentRange(
        formation.from ?: activity.period.from,
        formation.to ?: activity.period.to,
    )

    // 지금 활동 안에서 팀을 꾸릴 수 있는지: 켰고 기간 안이다(시작을 모르면 이미 시작, 끝을 모르면 끝나지 않음)
    fun formationOpen(activity: Activity, now: LocalDateTime): Boolean {
        if (!inActivity) return false
        val period = formationPeriod(activity)
        val start = period.from?.let { it.date.atTime(it.time ?: LocalTime.MIDNIGHT) }
        val end = period.to?.let { it.date.atTime(it.time ?: RecruitmentStatus.UNKNOWN_END) }
        return (start == null || now >= start) && (end == null || now <= end)
    }

    // 팀 인원이 범위 밖인지(호스트 배정의 경고, 지원할 때의 확인)
    fun fits(size: Int): Boolean = minMembers == null || size in minMembers..maxMembers!!

    companion object {
        const val MAX_MEMBERS = 50

        fun default(activityId: ActivityId) =
            TeamSettings(activityId, TeamApplyMode.INDIVIDUAL, null, null, false, MomentRange.UNKNOWN)

        private fun valid(ok: Boolean, field: String) {
            if (!ok) throw InvalidInputException("요청 값이 올바르지 않습니다: $field")
        }
    }
}

// 모집 마감(계약 "모집 마감이 따로 없는 활동은 활동 시작 일시(프로그램은 시작일)가 마감입니다"): 모집 마감 분, 없으면 활동 시작 분.
// 둘 다 모르면 null(마감이 없다). 개설자가 모집을 닫았으면 이미 마감이다
fun Activity.teamDeadlinePassed(now: LocalDateTime): Boolean {
    if (closedAt != null) return true
    val deadline = recruitment.to?.let { it.date.atTime(it.time ?: RecruitmentStatus.UNKNOWN_END) }
        ?: period.from?.let { it.date.atTime(it.time ?: LocalTime.MIDNIGHT) }
        ?: return false
    return now > deadline
}

// 활동이 시작했는지(팀 지원 취소는 시작 전까지). 시작을 모르면 시작하지 않은 것
fun Activity.started(now: LocalDateTime): Boolean =
    period.from?.let { now >= it.date.atTime(it.time ?: LocalTime.MIDNIGHT) } ?: false
