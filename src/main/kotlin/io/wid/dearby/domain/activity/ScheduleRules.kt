package io.wid.dearby.domain.activity

// 일정그룹과 선발 단계의 규칙과 묶기(Activity의 init과 resolve가 쓴다). Activity가 너무 커지지 않게 나눠 둔다

// 그룹에 붙인 항목은 이 활동의 것이고, 참가자가 속하는 구분(지원할 때 고름 · 호스트가 배정)의 것이다: 골라 담기 구분에는 아무도
// 속하지 않아 그 항목의 일정을 볼 사람이 없다(시간표 항목의 대상으로만 쓴다). 선발 일정이 든 그룹에는 지원할 때 고르는 구분의 항목만
// 붙인다(지원자가 자기 항목을 알아야 한다)
internal fun Activity.requireValidTargets() {
    val modes = trackGroups.flatMap { group -> group.tracks.map { it.id to group.mode } }.toMap()
    scheduleGroups.forEach { group ->
        val selection = group.schedules.any { it.phase == SchedulePhase.SELECTION }
        requireValid(
            group.target.trackIds.all { track ->
                val mode = modes[track]
                mode != null && mode != TrackMode.PICK && (!selection || mode == TrackMode.APPLY)
            },
            "scheduleGroups.trackIds",
        )
    }
}

// 선발 단계를 적은 활동의 선발 일정은 모두 그 단계 가운데 하나를 가리키고, 적지 않은 활동의 일정은 단계를 가리키지 않는다.
// 같은 단계의 같은 역할(진행 · 발표)이 한 사람에게 둘 이상 맞을 수 없다: 한 그룹에 둘이거나, 함께 맞을 수 있는 두 그룹에 있으면 막는다
internal fun Activity.requireValidStages() {
    requireValid(stages.size <= Activity.MAX_STAGE_COUNT, "selectionStages")
    requireValid(isDistinct(stages.map { it.id }), "selectionStages")
    requireValid(isDistinct(stages.map { it.name.lowercase() }), "selectionStages.name")
    val stageIds = stages.map { it.id }.toSet()
    val selection = allSchedules().filter { it.phase == SchedulePhase.SELECTION }
    val referenced = if (stages.isEmpty()) {
        selection.all { it.stage == null }
    } else {
        selection.all { it.stage?.stageId in stageIds }
    }
    requireValid(referenced, "schedules.stage")
    val groupOf = groupOfTrack()
    val targets = scheduleGroups
        .flatMap { group -> group.schedules.mapNotNull { it.stage }.map { it to group.target } }
        .groupBy({ it.first }, { it.second })
    val once = targets.values.all { same ->
        same.indices.all { i -> (i + 1..<same.size).none { j -> same[i].overlaps(same[j], groupOf) } }
    }
    requireValid(once, "schedules.stage")
}

// 그 일정들(한 사람에게 맞는 일정)의 선발 일정을 단계로 묶는다. 단계를 적지 않은 활동은 순서와 발표로 읽는 일정으로 묶고(SelectionStage.of),
// 적은 활동은 일정이 가리키는 단계로 묶는다: 그 사람에게 일정이 없고 다른 그룹에는 있는 단계는 건너뛰고, 어느 그룹에도 일정이 없는
// 단계는 날짜 없이 이름만 낸다
internal fun Activity.stagesOf(schedules: List<Schedule>): List<SelectionStage> {
    if (stages.isEmpty()) return SelectionStage.of(schedules, announcesByTitle())
    val dated = allSchedules().mapNotNull { it.stage?.stageId }.toSet()
    return stages.mapNotNull { stage ->
        val mine = schedules.filter { it.stage?.stageId == stage.id }
        if (mine.isEmpty() && stage.id in dated) return@mapNotNull null
        SelectionStage(
            id = stage.id,
            name = stage.name,
            steps = mine.filter { it.stage?.role == StageRole.STEP },
            announcement = mine.firstOrNull { it.stage?.role == StageRole.ANNOUNCEMENT },
        )
    }
}

// 단계를 적지 않은 활동에서 단계를 끝맺는 발표를 제목으로 읽는지(SelectionStage.isAnnouncement, docs/api/participation.md "선발 단계 묶기").
// 바깥에서 지원하는 활동이 선발 일정 어디에도 통과 선택지(PASSED)를 달지 않았으면 제목으로 읽는다: 수집한 활동은 선택지 없이 들어와
// 통과 선택지로만 묶으면 모든 선발 일정이 한 단계로 몰린다. 하나라도 달았으면 관리자가 발표를 정한 것이므로 통과 선택지로만 읽는다.
// 앱 참여 활동은 단계를 적지 않으면 단계가 하나라(계약 "단계를 나누지 않은 활동은 단계가 하나") 제목으로 나누지 않는다
internal fun Activity.announcesByTitle(): Boolean = joining.mode == JoinMode.EXTERNAL &&
    allSchedules().none { schedule ->
        schedule.phase == SchedulePhase.SELECTION && schedule.statusOptions.any { it.kind == StatusKind.PASSED }
    }

// 선발 단계를 적은 활동의 일정은 선발 일정을 단계 순서(진행, 발표)로 세워 앞에 둔다. 적지 않은 활동은 그대로다
internal fun Activity.inStageOrder(schedules: List<Schedule>): List<Schedule> {
    if (stages.isEmpty()) return schedules
    val order = stages.mapIndexed { index, stage -> stage.id to index }.toMap()
    val (selection, others) = schedules.partition { it.stage != null }
    return selection.sortedWith(compareBy({ order.getValue(it.stage!!.stageId) }, { it.stage!!.role })) + others
}

// 일정이 갈리는 구분을 다 고르기 전에 보이는 단계(계약 "공통 과정의 단계 이름만", resolved는 지금까지 고른 항목으로 해석한 값).
// 단계를 적은 활동은 적은 단계 모두(이름만)다. 적지 않은 활동은 지금 고른 항목으로 아직 맞을 수 있는 모든 그룹의 일정을 묶어 단계의 이름을
// 정하고, 그 가운데 지금 맞는 일정이 하나라도 있는 단계만 그 일정과 함께 낸다(항목의 일정이 단계의 이름을 주는 활동에서 고르기 전에도
// 이름이 같게)
fun Activity.stageNames(resolved: ResolvedActivity): List<SelectionStage> {
    if (stages.isNotEmpty()) return stages.map { SelectionStage(it.id, it.name, emptyList(), null) }
    val chosen = TrackTarget(resolved.tracks.map { it.id })
    val groupOf = groupOfTrack()
    val mine = resolved.schedules.map { it.id }.toSet()
    return SelectionStage.of(
        scheduleGroups.filter { it.target.overlaps(chosen, groupOf) }.flatMap { it.schedules },
        announcesByTitle(),
    )
        .filter { stage -> stage.schedules.any { it.id in mine } }
        .map { stage ->
            stage.copy(
                steps = stage.steps.filter { it.id in mine },
                announcement = stage.announcement?.takeIf { it.id in mine },
            )
        }
}

// 항목이 딸린 구분
internal fun Activity.groupOfTrack(): Map<TrackId, TrackGroupId> =
    trackGroups.flatMap { group -> group.tracks.map { it.id to group.id } }.toMap()
