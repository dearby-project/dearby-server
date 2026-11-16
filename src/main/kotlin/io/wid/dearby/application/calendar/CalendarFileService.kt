package io.wid.dearby.application.calendar

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.calendar.required.CalendarLinks
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.JoinMode
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.calendar.CalendarFile
import io.wid.dearby.domain.calendar.IcsCalendar
import io.wid.dearby.domain.program.ProgramMode
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 파일로 받기(docs/api/calendar-feed.md "파일로 받기"): 활동 하나(이벤트, 프로그램의 일정 전체)나 일정 하나를 ics 파일 하나로.
// 받은 시점의 내용이다(반영되지 않는다). 무엇을 넣을지는 CalendarFile이 정한다
@Service
class CalendarFileService(
    private val activityService: ActivityService,
    private val participationService: ParticipationService,
    private val calendarLinks: CalendarLinks,
) {

    /**
     * 활동 하나의 ics 글. 확정된 참가자는 내 구분으로 해석한 일정을 바쁨으로, 방문자는 trackIds(고른 구분, 없으면 공통 일정만)로 해석한 일정을 한가함으로.
     * 승인이 필요한 활동(APPROVAL)은 확정된 참가자만 받는다(계약 "파일로 받기도 확정된 뒤에만 됩니다").
     * @throws NotFoundException 없는 활동이거나 열리지 않을 때
     * @throws ConflictException 승인이 필요한 활동인데 확정되지 않았을 때(NOT_CONFIRMED)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun activity(activityId: ActivityId, trackIds: List<TrackId>, viewer: User?): IcsFile =
        file(activityId, null, trackIds, viewer)

    /**
     * 일정 하나의 ics 글. 규칙은 activity와 같다. 그 일정이 해석한 일정에 없으면(다른 구분의 일정, 선발 일정, 날짜 없는 일정) 404다.
     * @throws NotFoundException 없는 일정(SCHEDULE_NOT_FOUND)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun schedule(scheduleId: ScheduleId, trackIds: List<TrackId>, viewer: User?): IcsFile {
        val activityId = activityService.findIdBySchedule(scheduleId) ?: throw scheduleNotFound(scheduleId)
        return file(activityId, scheduleId, trackIds, viewer)
    }

    private fun file(activityId: ActivityId, scheduleId: ScheduleId?, trackIds: List<TrackId>, viewer: User?): IcsFile {
        val view = activityService.get(activityId, viewer)
        val mine = viewer?.let { participationService.find(it.id, activityId) }
        val confirmed = mine?.state?.participant == true
        if (view.activity.joining.mode == JoinMode.APPROVAL && !confirmed) {
            throw ConflictException(
                "승인된 뒤에 캘린더 파일을 받을 수 있습니다",
                "Calendar file before confirmation: $activityId",
                "NOT_CONFIRMED",
            )
        }
        val events = CalendarFile.events(
            activity = view.activity,
            trackIds = if (confirmed) mine.participation.trackIds else trackIds,
            event = view.program.program.kind.mode == ProgramMode.EVENT,
            confirmed = confirmed,
            pageUrl = calendarLinks.activityUrl(activityId),
            scheduleId = scheduleId,
        )
        if (scheduleId != null && events.isEmpty()) throw scheduleNotFound(scheduleId)
        return IcsFile(
            view.activity.name,
            IcsCalendar(view.activity.name, events).write(OffsetDateTime.now(ZoneOffset.UTC)),
        )
    }

    private fun scheduleNotFound(scheduleId: ScheduleId) =
        NotFoundException("일정을 찾을 수 없습니다", "Schedule not found: $scheduleId", "SCHEDULE_NOT_FOUND")
}

// 파일 이름에 쓸 활동 이름과 ics 글
data class IcsFile(val name: String, val body: String)
