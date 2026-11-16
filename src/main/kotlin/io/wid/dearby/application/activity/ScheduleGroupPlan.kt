package io.wid.dearby.application.activity

import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.ScheduleGroup
import io.wid.dearby.domain.activity.ScheduleGroupId
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.activity.TrackTarget

// 본문의 일정을 어느 일정그룹에 둘지 정한다(ActivityService). 본문은 기본 일정(항목 없음)과 항목 하나의 일정을 목록 하나씩으로만 보내지만
// 저장된 활동은 같은 대상의 그룹이 여럿일 수 있다: V57이 옮긴 활동은 대신하던 일정의 자리를 지키려고 기본 일정을 여러 그룹에 나눠 두었고
// 합친 일정의 순서가 그룹 순서에 달려 있다. 그래서 고칠 때 지금의 그룹과 순서를 지킨다.
//  · 이미 있는 일정(id)은 보낸 대상이 같으면 있던 그룹에 그대로 둔다.
//  · 새 일정과 대상이 바뀐 일정은 본문에서 바로 앞 일정이 든 그룹에 넣는다. 앞 일정이 없으면 그 대상의 첫 그룹, 그런 그룹이 없으면 새 그룹이다.
//  · 그룹의 순서: (새로 생긴 기본 그룹), 지금 있는 그룹들(그 순서 그대로), 새로 생긴 항목 하나의 그룹(본문 순서), 본문의 새 그룹(explicit 가운데 새 것).
//  · 일정이 하나도 남지 않은 그룹은 없앤다. explicit(항목을 둘 이상 붙인 그룹)은 본문 그대로이고 본문에 없는 그런 그룹은 없앤다.
// current는 지금 활동의 그룹, explicit은 본문의 scheduleGroups(id는 이미 정했다), newId는 새 그룹의 id다
internal class ScheduleGroupPlan(
    private val current: List<ScheduleGroup>,
    private val explicit: List<ScheduleGroup>,
    private val newId: () -> ScheduleGroupId,
) {
    private val explicitIds = explicit.map { it.id }.toSet()

    // 본문의 목록으로 채울 수 있는 지금의 그룹(항목이 없거나 하나, explicit으로 보낸 것은 뺀다)
    private val reusable = current.filter { it.target.trackIds.size <= 1 && it.id !in explicitIds }
    private val home = reusable.flatMap { group -> group.schedules.map { it.id to group } }.toMap()
    private val placed = mutableMapOf<ScheduleGroupId, MutableList<Schedule>>()
    private val created = linkedMapOf<List<TrackId>, ScheduleGroupId>()

    // 대상(trackIds: 비었거나 항목 하나)이 같은 일정들을 본문 순서대로 그룹에 둔다
    fun place(trackIds: List<TrackId>, schedules: List<Schedule>) {
        var previous: ScheduleGroupId? = null
        schedules.forEach { schedule ->
            val group = home[schedule.id]?.takeIf { it.target.trackIds == trackIds }?.id
                ?: previous
                ?: reusable.firstOrNull { it.target.trackIds == trackIds }?.id
                ?: created.getOrPut(trackIds, newId)
            placed.getOrPut(group) { mutableListOf() } += schedule
            previous = group
        }
    }

    fun groups(): List<ScheduleGroup> {
        val fresh = created.map { (trackIds, id) -> ScheduleGroup(id, TrackTarget(trackIds), placed.getValue(id)) }
        val kept = current.mapNotNull { group ->
            explicit.firstOrNull { it.id == group.id }
                ?: placed[group.id]?.let { ScheduleGroup(group.id, group.target, it) }
        }
        val currentIds = current.map { it.id }.toSet()
        return fresh.filter { it.target.everyone } + kept + fresh.filterNot { it.target.everyone } +
            explicit.filter { it.id !in currentIds }
    }
}
