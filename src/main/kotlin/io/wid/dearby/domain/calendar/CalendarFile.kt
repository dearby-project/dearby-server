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
        confirmed: Boolean,
        pageUrl: String?,
        scheduleId: ScheduleId? = null,
    ): List<IcsEvent> {
        // "모두에게 공개"인 활동의 링크는 누구에게나 보이므로 방문자 파일에도 싣는다(계약 "장소와 온라인")
        val links = confirmed || activity.onlineLinksPublic
        val resolved = activity.resolve(trackIds)
        val schedules = resolved.schedules
            .filter { it.phase == SchedulePhase.ACTIVITY && it.from != null }
            .filter { scheduleId == null || it.id == scheduleId }
        // 일정이 없으면 활동 기간 하나(받는 사람이 직접 누른 일이라 프로그램 종류도 낸다)
        if (schedules.isEmpty() && scheduleId == null) {
            return listOfNotNull(CalendarEntries.periodEvent(activity, resolved, confirmed, pageUrl))
        }
        return schedules.flatMap { schedule ->
            val main = IcsEvent(
                uid = CalendarEntries.uid("schedule", schedule.id.toString()),
                summary = "${schedule.title} · ${activity.name}",
                start = schedule.from!!,
                end = schedule.to,
                busy = confirmed,
                place = schedule.place ?: resolved.place.takeIf { schedule.onlineUrl == null },
                onlineUrl = schedule.onlineUrl?.takeIf { links },
                pageUrl = pageUrl,
                repeat = schedule.repeat,
                exdates = schedule.holidayDates(),
            )
            listOf(main) + CalendarEntries.exceptionEvents(schedule, main, activity.name, links = links)
        }
    }
}
