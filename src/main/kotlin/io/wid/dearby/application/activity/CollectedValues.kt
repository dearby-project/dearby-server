package io.wid.dearby.application.activity

import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.ScheduleGroup
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.TrackTarget
import io.wid.dearby.domain.collection.CollectedActivity
import java.util.UUID

// 수집한 값을 이미 있는 활동에 반영할 때의 값(docs/api/collection.md "반영"). 활동 규칙으로 확인한 도메인 값이다.
// 어느 칸을 바꿀지는 부르는 쪽이 칸 목록(CollectedField)으로 정한다: 수집은 값이 있는 칸만, 정답 라벨은 고친 칸만 바꾼다
data class CollectedValues(
    val name: String,
    val recruitment: MomentRange,
    val period: MomentRange,
    val place: Place?,
    val applyUrl: String?,
    val officialUrl: String?,
    val description: String?,
    val descriptionSourceUrl: String?,
    val eligibility: List<String>,
    val preferredEligibility: List<String>,
    val fee: String?,
    val benefits: List<String>,
    val schedules: List<CollectedScheduleValue>,
)

data class CollectedScheduleValue(
    val phase: SchedulePhase,
    val title: String,
    val from: Moment?,
    val to: Moment?,
    val dateLabel: String?,
    val sourceUrl: String? = null, // 그 항목의 원문 링크. 합치기에는 쓰지 않고 반영 뒤 따로 적는다(ActivityService.recordCollectionSource)
)

// 수집한 일정을 활동의 기본 일정(항목을 붙이지 않은 그룹)에 합친다. 같은 묶음(phase)에 제목이 같은(정리해 견줌) 일정이 있으면 그 일정의
// 날짜만 바꾸고 id · 상태 선택지 · 단계 · 장소는 지킨다(참가자의 단계 기록이 남는다). 없으면 첫 기본 그룹 끝에 새 일정으로 붙인다.
// replace가 아니면 수집에 없는 기존 일정은 그대로 두고(운영자가 더한 일정을 지우지 않는다), replace면(정답 라벨) 지운다.
// 반복 일정은 날짜를 옮기면 규칙이 어긋날 수 있어 손대지 않는다
internal object CollectedScheduleMerge {

    fun merge(current: Activity, collected: List<CollectedScheduleValue>, replace: Boolean): List<ScheduleGroup> {
        val byKey = current.schedules.groupBy { key(it.phase, it.title) }
        val matched = mutableSetOf<ScheduleId>()
        val updated = mutableMapOf<ScheduleId, Schedule>()
        val added = mutableListOf<Schedule>()
        collected.forEach { value ->
            val existing = byKey[key(value.phase, value.title)].orEmpty().firstOrNull { it.id !in matched }
            if (existing != null) {
                matched += existing.id
                updated[existing.id] = withDates(existing, value)
            } else {
                added += Schedule.create(
                    UUID.randomUUID(),
                    value.phase,
                    value.title,
                    value.from,
                    value.to,
                    value.dateLabel,
                    emptyList(),
                    null,
                    null,
                    null,
                )
            }
        }
        val groups = current.scheduleGroups.map { group ->
            if (!group.target.everyone) {
                group
            } else {
                group.copy(
                    schedules = group.schedules.mapNotNull { schedule ->
                        updated[schedule.id] ?: schedule.takeUnless { replace && it.id !in matched }
                    },
                )
            }
        }
        val first = groups.indexOfFirst { it.target.everyone }
        return when {
            added.isEmpty() -> groups

            first < 0 -> listOf(ScheduleGroup(UUID.randomUUID(), TrackTarget.EVERYONE, added)) + groups

            else -> groups.mapIndexed { index, group ->
                if (index == first) group.copy(schedules = group.schedules + added) else group
            }
        }
    }

    private fun withDates(existing: Schedule, value: CollectedScheduleValue): Schedule {
        if (existing.repeat != null) return existing
        return Schedule.create(
            existing.id,
            existing.phase,
            value.title,
            value.from,
            value.to,
            value.dateLabel,
            existing.statusOptions,
            existing.place,
            existing.onlineUrl,
            null,
            existing.stage,
        )
    }

    // 수집한 일정마다 원문 링크가 있으면 합친 활동의 같은 기본 일정(merge와 같은 짝짓기: 같은 묶음 · 같은 제목의 아직 짝이 없는 첫 일정) id에 잇는다
    fun sourceLinks(activity: Activity, collected: List<CollectedScheduleValue>): Map<ScheduleId, String> {
        val byKey = activity.schedules.groupBy { key(it.phase, it.title) }
        val matched = mutableSetOf<ScheduleId>()
        val links = mutableMapOf<ScheduleId, String>()
        collected.forEach { value ->
            val schedule =
                byKey[key(value.phase, value.title)].orEmpty().firstOrNull { it.id !in matched } ?: return@forEach
            matched += schedule.id
            value.sourceUrl?.let { links[schedule.id] = it }
        }
        return links
    }

    private fun key(phase: SchedulePhase, title: String) = "${phase.name}:${CollectedActivity.key(title)}"
}
