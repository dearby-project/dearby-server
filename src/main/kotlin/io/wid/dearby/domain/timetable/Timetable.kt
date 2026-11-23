package io.wid.dearby.domain.timetable

import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.activity.TrackMode
import io.wid.dearby.domain.activity.TrackTarget
import io.wid.dearby.domain.activity.cleaned
import io.wid.dearby.domain.activity.groupOfTrack
import io.wid.dearby.domain.activity.isDistinct
import io.wid.dearby.domain.activity.isOneLine
import io.wid.dearby.domain.activity.requireValid
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.UUID

typealias TimetableItemId = UUID

// 활동의 시간표(docs/api/timetable.md, 계약 "일정과 시간표"): 호스트가 고른 기본 보기와 시간표 항목 전부.
// 항목은 활동(이벤트)의 전체 시간이나 일정 하나(scheduleId)에 딸린다. 불변이고 규칙은 init이 본다(#35).
// 활동과 맞는지(일정 · 대상 항목이 그 활동의 것인지, 같은 대상끼리 겹치지 않는지)는 Timetable.of가 활동을 받아 본다
data class Timetable(val activityId: ActivityId, val view: TimetableView, val items: List<TimetableItem>) {
    init {
        requireValid(items.size <= MAX_ITEM_COUNT, "items")
        requireValid(isDistinct(items.map { it.id }), "items.id")
    }

    companion object {
        const val MAX_ITEM_COUNT = 500

        /**
         * 그 활동의 시간표. 항목의 일정은 그 활동의 일정이고(없으면 활동의 전체 시간에 딸린다) 대상 항목은 그 활동의 구분 항목이다.
         * 한 일정(활동) 안에서 대상이 똑같은 항목끼리는 시간이 겹칠 수 없다(대상이 다르면 겹쳐도 된다). 항목은 그 일정(활동 기간)의
         * 전체 시간 안에 있어야 한다(전체 시간의 시작과 끝을 모두 알 때만 본다)
         */
        fun of(activity: Activity, view: TimetableView, items: List<TimetableItem>): Timetable {
            val schedules = activity.allSchedules().associateBy { it.id }
            requireValid(items.all { it.scheduleId == null || it.scheduleId in schedules }, "items.scheduleId")
            val tracks = activity.trackGroups.flatMap { group -> group.tracks.map { it.id } }.toSet()
            requireValid(items.all { item -> item.trackIds.all { it in tracks } }, "items.trackIds")
            items.groupBy { it.scheduleId to it.trackIds.toSet() }.values.forEach { same ->
                val sorted = same.sortedBy { it.start }
                requireValid(sorted.zipWithNext().none { (a, b) -> b.start < a.end }, "items.start, items.end")
            }
            requireValid(
                items.all { item ->
                    val whole = item.scheduleId?.let { schedules.getValue(it) }?.let { MomentRange(it.from, it.to) }
                        ?: activity.period
                    item.within(whole)
                },
                "items.start, items.end",
            )
            return Timetable(activity.id, view, items)
        }
    }
}

// 호스트가 고르는 기본 보기. DB(activity_timetables.view)·JSON에 이름 그대로 쓴다
enum class TimetableView {
    GRID, // 격자: 가로는 트랙, 세로는 시간
    LIST, // 목록: 시간 순서
}

// 그 일정(활동)의 시작 날짜에서 며칠째(0부터)의 몇 시. 날짜를 직접 두지 않아 일정의 날짜가 바뀌거나 반복되어도 따라간다
data class DayTime(val day: Int, val time: LocalTime) : Comparable<DayTime> {
    init {
        requireValid(day in 0..MAX_DAY, "items.start.day")
        requireValid(time.second == 0 && time.nano == 0, "items.start.time")
    }

    override fun compareTo(other: DayTime): Int = compareValuesBy(this, other, { it.day }, { it.time })

    // 시작 날짜가 anchor인 회차에서의 순간
    fun on(anchor: LocalDate): LocalDateTime = anchor.plusDays(day.toLong()).atTime(time)

    // 시작 날짜가 anchor인 회차에서의 날짜와 시각
    fun momentOn(anchor: LocalDate): Moment = Moment(anchor.plusDays(day.toLong()), time)

    companion object {
        const val MAX_DAY = 30
    }
}

// 시간표 항목 하나. trackIds는 대상 항목이고 비면 공통 항목이다(읽는 법은 일정그룹과 같다, TrackTarget).
// 쉬는 시간(BREAK)은 제목과 시각만 있다: 다른 칸은 create가 비운다
data class TimetableItem(
    val id: TimetableItemId,
    val scheduleId: ScheduleId?,
    val kind: TimetableItemKind,
    val title: String,
    val description: String?,
    val start: DayTime,
    val end: DayTime,
    val place: Place?,
    val onlineUrl: String?,
    val trackIds: List<TrackId>,
    val tags: List<String>,
    val label: String?,
    val audience: String?,
    val speakers: List<Speaker>,
    val parts: List<TimetablePart>,
    val sourceUrl: String?,
    // 자동 수집이 넣은 항목인지(docs/api/timetable.md "수집으로 들어온 항목"). 다시 수집해 반영하면 수집 항목만 수집값으로 맞추고 손으로 넣은 항목은 그대로 둔다.
    // 호스트가 시간표를 통째로 바꿔도 그대로 이어진다(TimetableService.replace)
    val collected: Boolean = false,
) {
    init {
        requireValid(isOneLine(title, TITLE_MAX_LENGTH), "items.title")
        requireValid(description == null || description.length in 1..DESCRIPTION_MAX_LENGTH, "items.description")
        requireValid(start < end, "items.end")
        requireValid(onlineUrl == null || Activity.isUrl(onlineUrl), "items.onlineUrl")
        requireValid(sourceUrl == null || Activity.isUrl(sourceUrl), "items.sourceUrl")
        requireValid(isDistinct(trackIds), "items.trackIds")
        requireValid(
            tags.size <= MAX_TAG_COUNT && tags.all { isOneLine(it, TAG_MAX_LENGTH) } && isDistinct(tags),
            "items.tags",
        )
        requireValid(label == null || isOneLine(label, LABEL_MAX_LENGTH), "items.label")
        requireValid(audience == null || isOneLine(audience, AUDIENCE_MAX_LENGTH), "items.audience")
        requireValid(speakers.size <= MAX_SPEAKER_COUNT, "items.speakers")
        requireValid(parts.size <= MAX_PART_COUNT, "items.parts")
        val bare = listOf(description, place, onlineUrl, label, audience, sourceUrl).all { it == null } &&
            trackIds.isEmpty() && tags.isEmpty() && speakers.isEmpty() && parts.isEmpty()
        requireValid(kind == TimetableItemKind.ITEM || bare, "items.kind")
    }

    // 골라 담는 항목인지: 일반 항목이고 대상에 골라 담기 구분의 항목이 있다(계약 "항목 담기")
    fun pickable(activity: Activity): Boolean =
        kind == TimetableItemKind.ITEM && trackIds.any { it in pickTracks(activity) }

    // 그 구분 항목들(mine: 참가자가 속한 항목)의 사람이 대상인지. 대상 가운데 참가자가 속하는 구분(지원할 때 고름 · 호스트가 배정)의
    // 항목만 일정그룹과 같은 법으로 읽는다(TrackTarget: 다른 구분은 "그리고", 같은 구분은 "또는"). 골라 담기 구분의 항목은 아무도 속하지
    // 않아 보지 않는다: 공통 항목과 골라 담기 구분만 가리키는 항목은 누구에게나 해당한다
    fun appliesTo(activity: Activity, mine: Collection<TrackId>): Boolean {
        val pick = pickTracks(activity)
        return TrackTarget(trackIds.filter { it !in pick }).matches(mine.toSet(), activity.groupOfTrack())
    }

    // 전체 시간(whole: 일정의 시작과 끝, 일정이 없으면 활동 기간) 안에 있는지. 시작과 끝을 모두 알 때만 본다.
    // 시각을 모르는 전체 시간은 그날 00:00부터 끝 날짜의 자정(다음 날 00:00)까지다
    internal fun within(whole: MomentRange): Boolean {
        val from = whole.from ?: return true
        val to = whole.to ?: return true
        val opens = from.date.atTime(from.time ?: LocalTime.MIN)
        val closes = to.time?.let { to.date.atTime(it) } ?: to.date.plusDays(1).atStartOfDay()
        return start.on(from.date) >= opens && end.on(from.date) <= closes
    }

    private fun pickTracks(activity: Activity): Set<TrackId> = activity.trackGroups
        .filter { it.mode == TrackMode.PICK }
        .flatMap { group -> group.tracks.map { it.id } }
        .toSet()

    companion object {
        const val TITLE_MAX_LENGTH = 100 // timetable_items.title
        const val DESCRIPTION_MAX_LENGTH = 2000 // timetable_items.description
        const val MAX_TAG_COUNT = 5
        const val TAG_MAX_LENGTH = 20 // timetable_items.tags
        const val LABEL_MAX_LENGTH = 30 // timetable_items.label
        const val AUDIENCE_MAX_LENGTH = 200 // timetable_items.audience
        const val MAX_SPEAKER_COUNT = 10
        const val MAX_PART_COUNT = 10

        // 글 칸을 정리한 항목(NFC, 앞뒤 공백. 비면 없는 칸). 쉬는 시간은 제목과 시각만 남긴다. id는 application이 정한다
        @Suppress("LongParameterList") // 항목의 칸 그대로다
        fun create(
            id: TimetableItemId,
            scheduleId: ScheduleId?,
            kind: TimetableItemKind,
            title: String,
            description: String?,
            start: DayTime,
            end: DayTime,
            place: Place?,
            onlineUrl: String?,
            trackIds: List<TrackId>,
            tags: List<String>,
            label: String?,
            audience: String?,
            speakers: List<Speaker>,
            parts: List<TimetablePart>,
            sourceUrl: String?,
            collected: Boolean = false,
        ): TimetableItem {
            val item = kind == TimetableItemKind.ITEM
            return TimetableItem(
                id = id,
                scheduleId = scheduleId,
                kind = kind,
                title = cleaned(title),
                description = description?.let(::cleaned)?.ifEmpty { null }.takeIf { item },
                start = start,
                end = end,
                place = place.takeIf { item },
                onlineUrl = onlineUrl.takeIf { item },
                trackIds = if (item) trackIds else emptyList(),
                tags = if (item) tags.map(::cleaned) else emptyList(),
                label = label?.let(::cleaned)?.ifEmpty { null }.takeIf { item },
                audience = audience?.let(::cleaned)?.ifEmpty { null }.takeIf { item },
                speakers = if (item) speakers else emptyList(),
                parts = if (item) parts else emptyList(),
                sourceUrl = sourceUrl.takeIf { item },
                collected = collected,
            )
        }
    }
}

// 항목의 종류. DB(timetable_items.kind)·JSON에 이름 그대로 쓴다
enum class TimetableItemKind {
    ITEM, // 일반 항목: 상세가 있고 담을 수 있다
    BREAK, // 쉬는 시간: 제목과 시각만(점심, 휴식)
}

// 발표자: 이름만 필수다. Dearby 회원과 잇지 않고 글자로만 적는다
data class Speaker(val name: String, val affiliation: String?, val bio: String?, val imageUrl: String?) {
    init {
        requireValid(isOneLine(name, NAME_MAX_LENGTH), "items.speakers.name")
        requireValid(affiliation == null || isOneLine(affiliation, TEXT_MAX_LENGTH), "items.speakers.affiliation")
        requireValid(bio == null || isOneLine(bio, TEXT_MAX_LENGTH), "items.speakers.bio")
        requireValid(imageUrl == null || Activity.isUrl(imageUrl), "items.speakers.imageUrl")
    }

    companion object {
        const val NAME_MAX_LENGTH = 50
        const val TEXT_MAX_LENGTH = 200

        fun create(name: String, affiliation: String?, bio: String?, imageUrl: String?) = Speaker(
            cleaned(name),
            affiliation?.let(::cleaned)?.ifEmpty { null },
            bio?.let(::cleaned)?.ifEmpty { null },
            imageUrl,
        )
    }
}

// 파트: 한 시간대에 여럿이 이어서 발표할 때의 한 꼭지
data class TimetablePart(val title: String, val description: String?, val speakers: List<Speaker>) {
    init {
        requireValid(isOneLine(title, TimetableItem.TITLE_MAX_LENGTH), "items.parts.title")
        requireValid(
            description == null || description.length in 1..TimetableItem.DESCRIPTION_MAX_LENGTH,
            "items.parts.description",
        )
        requireValid(speakers.size <= TimetableItem.MAX_SPEAKER_COUNT, "items.parts.speakers")
    }

    companion object {
        fun create(title: String, description: String?, speakers: List<Speaker>) =
            TimetablePart(cleaned(title), description?.let(::cleaned)?.ifEmpty { null }, speakers)
    }
}
