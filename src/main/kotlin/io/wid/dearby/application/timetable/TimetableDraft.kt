package io.wid.dearby.application.timetable

import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.domain.activity.Holiday
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.timetable.DayTime
import io.wid.dearby.domain.timetable.MyEntry
import io.wid.dearby.domain.timetable.Speaker
import io.wid.dearby.domain.timetable.Timetable
import io.wid.dearby.domain.timetable.TimetableItemId
import io.wid.dearby.domain.timetable.TimetableItemKind
import io.wid.dearby.domain.timetable.TimetablePart
import io.wid.dearby.domain.timetable.TimetableView
import java.time.LocalDateTime
import java.time.LocalTime

// 호스트가 시간표를 통째로 바꿀 때 보내는 값(PUT /v1/activities/{id}/timetable). 형식은 요청 DTO가 먼저 보고 정리와 규칙은
// Timetable · TimetableItem이 맡는다. 본문에 없는 항목은 지워진다
data class TimetableDraft(val view: TimetableView, val items: List<TimetableItemDraft>)

// 항목 하나. id가 있으면 그 활동의 그 항목을 고치는 것이고(담은 기록이 남는다) 없으면 새 항목이다
data class TimetableItemDraft(
    val id: TimetableItemId?,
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
)

// 응답에 보여 줄 시간표("전체" 보기): 활동과 시간표, 접속 링크를 볼 수 있는 항목의 id(계약 "장소와 온라인": 접속 링크는 확정된 참가자 가운데
// 그 항목의 대상에 속한 사람과 호스트에게만 보인다. 다른 사람에게는 온라인이라는 것만 보인다).
// participant는 보는 사람이 확정된 참가자인지("내 일정"이 있는지), picked는 그 사람이 담은 항목이다
data class TimetableResult(
    val activity: ActivityView,
    val timetable: Timetable,
    val linkVisible: Set<TimetableItemId>,
    val participant: Boolean = false,
    val picked: Set<TimetableItemId> = emptySet(),
)

// 항목을 담은 결과: 담은 항목, 그 항목과 시간이 겹치는 내 다른 항목(공통 · 내 구분의 항목. 겹친다고 알리되 막지 않는다),
// 같은 시간대여서 대신 뺀 골라 담는 항목(라디오 단추처럼. 되돌리기에 쓴다)
data class PickResult(
    val itemId: TimetableItemId,
    val overlaps: List<TimetableItemId>,
    val replaced: List<TimetableItemId>,
)

// 한 전체 시간(일정의 한 회차나 활동의 기간)과 그 안의 "내 일정". scheduleId가 null이면 활동의 전체 시간이다.
// from · to는 그 회차의 날짜와 시각(끝이 없는 일정은 to가 null), entries의 시각은 from의 날짜에서 센다
data class MyBlock(
    val activity: ActivityView,
    val scheduleId: ScheduleId?,
    val title: String?,
    val from: Moment?,
    val to: Moment?,
    val place: Place?,
    val onlineUrl: String?,
    val entries: List<MyEntry>,
    val changed: List<String> = emptyList(), // 이 회차만 바꾼 칸(title · from · to · place · onlineUrl). 바꾼 값은 위 칸에 이미 들어 있다
    val cancelled: Boolean = false, // 취소한 회차(지우지 않고 보인다)
    val makeup: Boolean = false, // 보강으로 표시한 일정
    val holiday: Holiday? = null, // 시작한 날이 쉬는 날이면 그 쉬는 날(반복이 아닌 일정 · 활동 기간만 쉬는 날에 놓일 수 있다)
) {
    // 시작과 끝의 순간(시각을 모르면 그날 00:00부터 끝 날짜의 23:59까지, 끝이 없으면 시작한 날의 끝까지). 날짜를 모르면 null
    fun span(): Pair<LocalDateTime, LocalDateTime>? {
        val start = from ?: return null
        val end = to ?: start.copy(time = null)
        return start.date.atTime(start.time ?: LocalTime.MIN) to
            end.date.atTime(end.time ?: LocalTime.of(LAST_HOUR, LAST_MINUTE))
    }

    private companion object {
        const val LAST_HOUR = 23
        const val LAST_MINUTE = 59
    }
}

// 한 활동의 "내 일정": 전체 시간마다의 내 항목과 고를 것이 남은 시간대, 담은 항목 수
data class MyActivityTimetable(val activity: ActivityView, val blocks: List<MyBlock>, val pickedCount: Int)

// 홈의 "오늘" 카드 하나(계약 "홈의 오늘과 내 활동"): 오늘의 전체 시간 하나와 지금 · 다음
data class TodayCard(val block: MyBlock, val state: TodayState, val current: MyEntry?, val next: MyEntry?)

enum class TodayState {
    BEFORE, // 시작 전
    LIVE, // 진행 중
    ENDED, // 끝났다(그날이 지나기 전까지 남긴다)
}
