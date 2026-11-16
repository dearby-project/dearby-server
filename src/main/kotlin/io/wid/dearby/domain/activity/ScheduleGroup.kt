package io.wid.dearby.domain.activity

import java.util.UUID

typealias ScheduleGroupId = UUID
typealias StageId = UUID

// 대상 트랙 집합(계약 "그룹에 붙은 트랙을 읽는 법"): 일정그룹, 시간표 항목(, 나중의 과제)이 누구의 것인지 정하는 항목(트랙)들.
// 서로 다른 구분의 항목은 "그리고", 같은 구분의 항목은 "또는"이고, 비어 있으면 모두다.
// 서울 + 대전 + AI = (서울이거나 대전)이면서 AI인 사람. 이 읽는 법은 여기 한 곳에만 둔다
data class TrackTarget(val trackIds: List<TrackId>) {

    // 아무 항목도 붙이지 않았다: 모두가 대상이다(기본 일정, 공통 항목)
    val everyone: Boolean get() = trackIds.isEmpty()

    // 고른 항목(chosen)의 사람이 대상인지. groupOf는 항목이 딸린 구분이다. 항목을 붙인 구분마다 그 가운데 하나를 골랐어야 한다
    // (그 구분을 고르지 않은 사람은 대상이 아니다)
    fun matches(chosen: Set<TrackId>, groupOf: Map<TrackId, TrackGroupId>): Boolean =
        byGroup(groupOf).values.all { tracks -> tracks.any { it in chosen } }

    // 두 대상에 함께 드는 사람이 있을 수 있는지: 둘 다 항목을 붙인 구분마다 겹치는 항목이 있다
    fun overlaps(other: TrackTarget, groupOf: Map<TrackId, TrackGroupId>): Boolean {
        val theirs = other.byGroup(groupOf)
        return byGroup(groupOf).all { (group, tracks) -> theirs[group]?.any { it in tracks } ?: true }
    }

    private fun byGroup(groupOf: Map<TrackId, TrackGroupId>): Map<TrackGroupId, List<TrackId>> =
        trackIds.filter { it in groupOf }.groupBy { groupOf.getValue(it) }

    companion object {
        val EVERYONE = TrackTarget(emptyList())
    }
}

// 일정그룹(계약 "트랙마다 다른 선발 과정"): 일정의 묶음이고 붙인 항목(target)이 누구의 일정인지 정한다.
// 항목을 붙이지 않은 그룹이 기본 일정이다. 한 사람의 일정은 자기 항목에 맞는 모든 그룹의 일정을 그룹 순서대로 더한 것이다
// (덮어쓰기도 우선순위도 없다). id는 활동을 고쳐도 그대로다
data class ScheduleGroup(val id: ScheduleGroupId, val target: TrackTarget, val schedules: List<Schedule>) {
    init {
        requireValid(isDistinct(target.trackIds), "scheduleGroups.trackIds")
        requireValid(schedules.size <= Activity.MAX_SCHEDULE_COUNT, "scheduleGroups.schedules")
    }

    companion object {
        // 기본 일정 하나와 항목마다의 일정으로 만든 그룹들(옛 모양의 본문, legacy 가져오기): 기본 그룹, 그다음 항목 순서대로 그 항목
        // 하나를 붙인 그룹. 일정이 없는 그룹은 만들지 않는다. id는 application이 정한다(newId)
        fun of(
            base: List<Schedule>,
            byTrack: List<Pair<TrackId, List<Schedule>>>,
            newId: () -> ScheduleGroupId,
        ): List<ScheduleGroup> {
            val single = byTrack.map { (track, schedules) -> TrackTarget(listOf(track)) to schedules }
            return (listOf(TrackTarget.EVERYONE to base) + single)
                .filter { it.second.isNotEmpty() }
                .map { (target, schedules) -> ScheduleGroup(newId(), target, schedules) }
        }
    }
}

// 선발 단계의 이름(계약 "선발 단계"): 활동에 한 번 적는 공통 과정의 한 칸. 순서는 활동의 목록 순서다.
// 날짜는 여기 없고 이 단계를 가리키는 선발 일정(Schedule.stage)에 있다
data class StageDefinition(val id: StageId, val name: String) {
    init {
        requireValid(isOneLine(name, NAME_MAX_LENGTH), "selectionStages.name")
    }

    companion object {
        const val NAME_MAX_LENGTH = 30 // activity_selection_stages.name

        fun create(id: StageId, name: String) = StageDefinition(id, cleaned(name))
    }
}

// 선발 일정이 가리키는 단계와 그 단계에서의 역할
data class StageRef(val stageId: StageId, val role: StageRole)

// DB(activity_schedules.stage_role)·JSON에 이름 그대로 쓴다
enum class StageRole {
    STEP, // 진행 일시(시험 날, 면접 기간)
    ANNOUNCEMENT, // 발표 예정일
}
