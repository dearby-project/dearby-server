package io.wid.dearby.application.timetable

import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.collection.CollectedActivity
import io.wid.dearby.domain.timetable.Speaker
import io.wid.dearby.domain.timetable.TimetableItem
import io.wid.dearby.domain.timetable.TimetableItemKind
import java.time.LocalDateTime

// 수집한 시간표 항목 하나(docs/api/collection.md "수집한 시간표"). 활동 규칙으로 확인한 값이다(CollectedConversion).
// schedule은 딸린 블록(일정)의 제목이고 없으면 활동의 전체 시간이다. start · end는 날짜 + 시각이고 반영할 때 그 블록의 시작 날짜에서 센 {day, time}으로 바꾼다.
// track은 트랙 이름(반영할 때 활동의 구분 항목에 잇는다, CollectedActivityService.ensureCollectedTracks)
data class CollectedTimetableValue(
    val schedule: String?,
    val kind: TimetableItemKind,
    val title: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val place: Place?,
    val track: String?,
    val speakers: List<Speaker>,
    val description: String?,
    val sourceUrl: String?,
)

// 수집한 블록이 대신해 지우는 옛 조각 일정 하나: 블록의 제목과 그 일정(지우기 전의 모양). 내용은 그 블록의 시간표 항목으로 옮긴다
data class ReplacedSchedule(val blockTitle: String, val schedule: Schedule)

// 수집한 시간표를 반영한 결과(또는 반영하면 될 것, 미리 보기)의 수(docs/api/collection.md "반영 미리 보기")
data class CollectedTimetablePlan(
    val added: Int, // 새로 넣는 수집 항목
    val reused: Int, // 이미 있는 수집 항목을 이어 쓰는 수(id와 담은 기록이 남는다)
    val removed: Int, // 지우는 수집 항목(이번 수집에 없는 것. 담은 기록도 함께 지워진다)
    val kept: Int, // 그대로 두는 손 항목(옛 조각 일정에 딸려 블록으로 옮기는 것 포함)
    val fromSchedules: Int, // 옛 조각 일정을 옮긴 항목(added에 들어 있다)
    val skipped: Int, // 손 항목과 대상 · 시간이 겹쳐 넣지 않는 수집 항목
) {
    val total: Int get() = added + reused

    companion object {
        val NONE = CollectedTimetablePlan(0, 0, 0, 0, 0, 0)
    }
}

// 수집 항목의 짝짓기 · 옛 일정 옮기기(DB를 보지 않는다). 시각은 날짜가 붙은 순간(블록의 시작 날짜 + day)으로 견주어 반영 전(미리 보기)과
// 반영 뒤(블록 일정이 새로 생긴 뒤)가 같은 답을 낸다
internal object CollectedTimetableRules {

    // 짝짓기 열쇠로 쓰는 항목의 모양: 블록 제목 · 시작 · 끝 · 트랙 이름들 · 제목(모두 정리한 열쇠)
    data class Keyed(
        val block: String?,
        val start: LocalDateTime,
        val end: LocalDateTime,
        val tracks: Set<String>,
        val title: String?,
    )

    // 쉬는 시간 · 식사로 보이는 일정 제목(옛 조각 일정을 옮길 때 쉬는 시간으로)
    private val BREAK_TITLE = Regex("점심|식사|휴식|쉬는|브레이크|break|lunch|dinner|저녁 ?시간", RegexOption.IGNORE_CASE)

    fun keyed(value: CollectedTimetableValue) = Keyed(
        CollectedActivity.key(value.schedule),
        value.start,
        value.end,
        setOfNotNull(CollectedActivity.key(value.track)),
        CollectedActivity.key(value.title),
    )

    // 이미 있는 항목의 열쇠. 블록(또는 활동 기간)의 시작 날짜를 모르면 null(짝짓기에서 빠진다)
    fun keyed(item: TimetableItem, activity: Activity): Keyed? {
        val schedule = item.scheduleId?.let { id -> activity.allSchedules().firstOrNull { it.id == id } }
        val anchor = (if (schedule != null) schedule.from?.date else activity.period.from?.date) ?: return null
        val names = activity.trackGroups.flatMap { it.tracks }.associate { it.id to CollectedActivity.key(it.name)!! }
        return Keyed(
            schedule?.let { CollectedActivity.key(it.title) },
            item.start.on(anchor),
            item.end.on(anchor),
            item.trackIds.mapNotNull { names[it] }.toSet(),
            CollectedActivity.key(item.title),
        )
    }

    /**
     * 새로 넣을 수집 항목(wanted)마다 이어 쓸 이미 있는 수집 항목(existing)의 차례. 같은 블록에서 시작 · 끝 · 트랙이 같은 것을 먼저,
     * 없으면 같은 블록에서 제목이 같은 것을 고른다(시간이 바뀐 세션). 한 항목은 한 번만 짝이 된다
     */
    fun match(wanted: List<Keyed>, existing: List<Keyed?>): List<Int?> {
        val used = mutableSetOf<Int>()
        fun pick(predicate: (Keyed, Keyed) -> Boolean): List<Int?> = wanted.map { want ->
            existing.indices.firstOrNull { index ->
                index !in used && existing[index]?.let { predicate(want, it) } == true
            }?.also { used += it }
        }
        val exact = pick { a, b -> a.block == b.block && a.start == b.start && a.end == b.end && a.tracks == b.tracks }
        val byTitle = wanted.indices.map { index ->
            exact[index] ?: existing.indices.firstOrNull { other ->
                other !in used && existing[other]?.let {
                    it.block == wanted[index].block && it.title != null && it.title == wanted[index].title
                } == true
            }?.also { used += it }
        }
        return byTitle
    }

    /**
     * 옛 조각 일정을 블록의 시간표 항목으로 옮긴 값. 시작 · 끝 시각이 모두 있는 일정만 옮기고, 같은 블록의 수집 항목과 시간이 겹치는 것은 옮기지 않는다
     * (수집한 시간표가 이미 그 시간을 자세히 나눴다: "오전 세션"은 그 안의 세션들로 대신한다). 제목이 쉬는 시간 · 식사로 보이면 쉬는 시간이다
     */
    fun fromSchedules(replaced: List<ReplacedSchedule>, wanted: List<Keyed>): List<CollectedTimetableValue> =
        replaced.mapNotNull { (blockTitle, schedule) ->
            val from = schedule.from ?: return@mapNotNull null
            val to = schedule.to ?: return@mapNotNull null
            val start = from.date.atTime(from.time ?: return@mapNotNull null)
            val end = to.date.atTime(to.time ?: return@mapNotNull null)
            val block = CollectedActivity.key(blockTitle)
            val covered = wanted.any { it.block == block && it.start < end && start < it.end }
            if (covered || !start.isBefore(end)) return@mapNotNull null
            val rest = BREAK_TITLE.containsMatchIn(schedule.title)
            CollectedTimetableValue(
                schedule = blockTitle,
                kind = if (rest) TimetableItemKind.BREAK else TimetableItemKind.ITEM,
                title = schedule.title,
                start = start,
                end = end,
                place = if (rest) null else schedule.place,
                track = null,
                speakers = emptyList(),
                description = null,
                sourceUrl = schedule.sourceUrl.takeUnless { rest },
            )
        }

    // 블록 제목으로 활동의 일정을 찾는다: 활동 일정(ACTIVITY) 먼저, 없으면 묶음과 관계없이 제목이 같은 첫 일정
    fun blockOf(activity: Activity, title: String?): Schedule? {
        val key = CollectedActivity.key(title) ?: return null
        val all = activity.allSchedules().filter { CollectedActivity.key(it.title) == key }
        return all.firstOrNull { it.phase == SchedulePhase.ACTIVITY } ?: all.firstOrNull()
    }
}
