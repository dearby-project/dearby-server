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
import java.time.LocalDateTime
import java.time.LocalTime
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

    // drop: 수집한 블록이 대신하는 옛 조각 일정(blockReplacements). 합친 뒤 기본 일정에서 뺀다
    fun merge(
        current: Activity,
        collected: List<CollectedScheduleValue>,
        replace: Boolean,
        drop: Set<ScheduleId> = emptySet(),
    ): List<ScheduleGroup> {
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
                        updated[schedule.id]
                            ?: schedule.takeUnless { (replace && it.id !in matched) || it.id in drop }
                    },
                )
            }
        }.filterIndexed { index, group ->
            // 옛 조각 일정을 빼서 빈 기본 그룹은 지운다(일정마다 그룹이 하나인 옛 가져오기 활동)
            group.schedules.isNotEmpty() || current.scheduleGroups[index].schedules.none { it.id in drop }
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

    /**
     * 수집한 블록이 대신하는 옛 조각 일정(docs/api/collection.md "블록이 대신하는 옛 일정", 계약 "한 블록의 단위"). 하루의 진행을 여러 일정
     * (오프닝 키노트 · 오전 세션 · 쉬는 시간 · 오후 세션)으로 나눠 둔 활동을 다시 수집해 블록 하나(+ 시간표)가 오면, 그 블록의 시간 안에 완전히
     * 들어가는 옛 일정을 지우고 그 내용을 시간표 항목으로 옮긴다. 옛 일정이 되는 것은 모두 맞을 때만이다:
     * 기본 일정(항목을 붙이지 않은 그룹)의 활동 일정(ACTIVITY)이고, 시작 · 끝 시각이 모두 있으며(시간표 항목으로 옮길 수 있는 것. 날짜만 있는 일정은
     * 옮길 수 없어 지우지 않는다: FEConf 2025의 "Open Networking" · "Private After Party"), 반복이 아니며, 선발 단계 · 상태 선택지가 없고, 참가자가 고른 기록이
     * 없으며(recorded), 수집한 일정과 짝이 지어지지 않는다(같은 묶음 · 같은 제목이면 합치기가 날짜를 고치므로 옛 일정이 아니다).
     * 블록은 시작과 끝이 모두 있는 수집 일정(ACTIVITY)이다. 블록의 날짜만 있는 시각은 그날 00:00 ~ 다음 날 00:00으로 본다. 한 옛 일정은 처음 맞는 블록 하나에만 든다.
     * 블록이 대신하는 일정이 없으면 목록에 넣지 않는다
     */
    fun blockReplacements(
        current: Activity,
        collected: List<CollectedScheduleValue>,
        recorded: Set<ScheduleId>,
    ): List<BlockReplacement> {
        val collectedKeys = collected.map { key(it.phase, it.title) }.toSet()
        val candidates = current.scheduleGroups.filter { it.target.everyone }.flatMap { it.schedules }.filter {
            it.phase == SchedulePhase.ACTIVITY && it.from?.time != null && it.to?.time != null &&
                it.repeat == null && it.stage == null &&
                it.statusOptions.isEmpty() && it.id !in recorded && key(it.phase, it.title) !in collectedKeys
        }
        val taken = mutableSetOf<ScheduleId>()
        return collected.filter { it.phase == SchedulePhase.ACTIVITY && it.from != null && it.to != null }
            .mapNotNull { block ->
                val (opens, closes) = span(block.from!!, block.to)
                val inside = candidates.filter { it.id !in taken }.filter { schedule ->
                    val (from, to) = span(schedule.from!!, schedule.to)
                    from >= opens && to <= closes
                }
                taken += inside.map { it.id }
                inside.takeIf { it.isNotEmpty() }?.let { BlockReplacement(block, it) }
            }
    }

    // 일정의 시작과 끝 순간. 시각을 모르면 그날 00:00부터 끝 날짜의 다음 날 00:00까지, 끝이 없으면 시작한 날 하루다
    private fun span(from: Moment, to: Moment?): Pair<LocalDateTime, LocalDateTime> {
        val end = to ?: from
        val opens = from.date.atTime(from.time ?: LocalTime.MIN)
        val closes = end.time?.let { end.date.atTime(it) } ?: end.date.plusDays(1).atStartOfDay()
        return opens to closes
    }

    private fun key(phase: SchedulePhase, title: String) = "${phase.name}:${CollectedActivity.key(title)}"
}

// 수집한 블록 하나와 그 블록이 대신하는 옛 조각 일정(CollectedScheduleMerge.blockReplacements)
data class BlockReplacement(val block: CollectedScheduleValue, val schedules: List<Schedule>)
