package io.wid.dearby.application.schedulechange.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.Holiday
import io.wid.dearby.domain.activity.OccurrenceChange
import io.wid.dearby.domain.activity.ScheduleId
import java.time.LocalDate
import java.time.OffsetDateTime

// 쉬는 날 · 회차 예외 · 보강 표시의 저장소(activity_holidays, activity_schedule_exceptions, activity_schedule_makeups).
// 활동을 읽을 때 붙이는 것은 활동 저장소가 같은 표를 읽어서 한다. 구현은 adaptor/persistence
interface ScheduleExceptionRepository {

    // 활동의 쉬는 날(보낸 순서)
    fun findHolidays(activityId: ActivityId): List<Holiday>

    // 활동의 쉬는 날을 통째로 바꾼다
    fun replaceHolidays(activityId: ActivityId, holidays: List<Holiday>, at: OffsetDateTime)

    fun saveChange(scheduleId: ScheduleId, change: OccurrenceChange, by: UserId, at: OffsetDateTime)

    // 지운 행이 있으면 true
    fun deleteChange(scheduleId: ScheduleId, date: LocalDate): Boolean

    // 회차 예외 가운데 from 날짜부터의 것을 다른 일정으로 옮긴다("이 일정부터" 나누기)
    fun moveChanges(from: ScheduleId, to: ScheduleId, since: LocalDate)

    fun setMakeup(scheduleId: ScheduleId, makeup: Boolean, at: OffsetDateTime)
}
