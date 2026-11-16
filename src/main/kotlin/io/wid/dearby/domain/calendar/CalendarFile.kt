package io.wid.dearby.domain.calendar

import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.TrackId

// 파일로 받기(docs/api/calendar-feed.md "파일로 받기", 계약 "캘린더로 내보내기"의 "파일로 받기"): 이벤트 하나, 일정 하나, 또는 프로그램의
// 일정 전체를 받은 시점의 내용으로. 확정된 참가자가 받으면 바쁨이고 접속 링크를 싣는다. 확정되지 않은 방문자는 한가함이고 접속 링크를
// 싣지 않는다(계약 "참가자에게만 보이는 링크는 확정되지 않은 방문자가 받는 파일에 넣지 않습니다"). 시간표(담은 항목)는 적지 않는다.
// 반복 일정은 구독 주소와 같다(RRULE, 쉬는 날 EXDATE, 회차 예외 RECURRENCE-ID)
object CalendarFile {

    // trackIds는 일정을 해석할 구분(확정된 참가자는 내 구분, 방문자는 고른 구분), scheduleId가 있으면 그 일정 하나만. 그 일정이 해석한
    // 일정에 없으면 빈 목록이다
    @Suppress("LongParameterList") // 받는 사람과 대상을 정하는 값이다
    fun events(
        activity: Activity,
        trackIds: Collection<TrackId>,
        event: Boolean,
        confirmed: Boolean,
        pageUrl: String?,
        scheduleId: ScheduleId? = null,
    ): List<IcsEvent> {
        val resolved = activity.resolve(trackIds)
        val schedules = resolved.schedules
            .filter { it.phase == SchedulePhase.ACTIVITY && it.from != null }
            .filter { scheduleId == null || it.id == scheduleId }
        if (schedules.isEmpty() && scheduleId == null && event) {
            val start = resolved.period.from ?: return emptyList()
            val timed = start.time != null && resolved.period.to?.time != null
            return listOf(
                IcsEvent(
                    uid = CalendarEntries.uid("activity", activity.id.toString()),
                    summary = activity.name,
                    start = if (timed || resolved.period.to == null) start else start.copy(time = null),
                    end = resolved.period.to?.let { if (timed) it else it.copy(time = null) },
                    busy = confirmed,
                    place = resolved.place,
                    pageUrl = pageUrl,
                ),
            )
        }
        return schedules.flatMap { schedule ->
            val main = IcsEvent(
                uid = CalendarEntries.uid("schedule", schedule.id.toString()),
                summary = "${schedule.title} · ${activity.name}",
                start = schedule.from!!,
                end = schedule.to,
                busy = confirmed,
                place = schedule.place ?: resolved.place.takeIf { schedule.onlineUrl == null },
                onlineUrl = schedule.onlineUrl?.takeIf { confirmed },
                pageUrl = pageUrl,
                repeat = schedule.repeat,
                exdates = schedule.holidayDates(),
            )
            listOf(main) + CalendarEntries.exceptionEvents(schedule, main, activity.name, links = confirmed)
        }
    }
}
