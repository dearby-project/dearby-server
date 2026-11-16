package io.wid.dearby.application.timetable

import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.timetable.DayTime
import io.wid.dearby.domain.timetable.Speaker
import io.wid.dearby.domain.timetable.Timetable
import io.wid.dearby.domain.timetable.TimetableItemId
import io.wid.dearby.domain.timetable.TimetableItemKind
import io.wid.dearby.domain.timetable.TimetablePart
import io.wid.dearby.domain.timetable.TimetableView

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

// 응답에 보여 줄 시간표: 활동과 시간표, 접속 링크를 볼 수 있는 항목의 id(계약 "장소와 온라인": 접속 링크는 확정된 참가자 가운데
// 그 항목의 대상에 속한 사람과 호스트에게만 보인다. 다른 사람에게는 온라인이라는 것만 보인다)
data class TimetableResult(val activity: ActivityView, val timetable: Timetable, val linkVisible: Set<TimetableItemId>)
