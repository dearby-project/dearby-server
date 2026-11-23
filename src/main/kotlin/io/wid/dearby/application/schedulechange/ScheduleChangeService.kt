package io.wid.dearby.application.schedulechange

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.notification.NotificationDraft
import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.place.PlaceLocator
import io.wid.dearby.application.schedulechange.required.ScheduleExceptionRepository
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.Holiday
import io.wid.dearby.domain.activity.OccurrenceChange
import io.wid.dearby.domain.activity.PublicHolidays
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.notification.NotificationType
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID

// 쉬는 날과 반복 회차 예외(docs/api/activity.md "쉬는 날과 회차 예외", 계약 02 "반복 일정" · "쉬는 날과 보강").
// activity(활동 읽기 · 잠금 · 일정 나누기) · participation(확정된 참가자) · notification · authority를 한 방향으로 부르고 그쪽은 이것을 모른다.
// 바꾸는 규칙은 Schedule(requireChangeable, splitAt) · Holiday에 있다. 알림은 트랜잭션을 끝낸 뒤 확정된 앱 참여 신청자에게 남긴다
@Service
@Suppress("TooManyFunctions") // 쉬는 날 · 회차 예외 · 나누기 · 보강의 동작마다 하나다
class ScheduleChangeService(
    private val scheduleExceptionRepository: ScheduleExceptionRepository,
    private val activityService: ActivityService,
    private val participationService: ParticipationService,
    private val notificationService: NotificationService,
    private val authorityService: AuthorityService,
    private val transactionTemplate: TransactionTemplate,
    private val placeLocator: PlaceLocator,
) {

    /**
     * 활동의 쉬는 날과, 쉬는 날과 겹치는 반복이 아닌 일정(호스트에게 알려 줄 것). 활동을 볼 수 있으면 누구나 본다.
     * @throws NotFoundException 없는 활동이거나 열리지 않을 때
     */
    @Throws(NotFoundException::class)
    fun holidays(activityId: ActivityId, viewer: User?): HolidaysView =
        holidaysView(activityService.get(activityId, viewer).activity)

    /**
     * 활동의 쉬는 날을 통째로 바꾼다. 운영자이거나 activity.edit이 있어야 한다. 쉬는 날 때문에 새로 빠진 앞으로의 회차가 있으면 확정된
     * 참가자에게 알림을 한 번 남긴다(OCCURRENCE_SKIPPED, 계약 "게스트에게는 쉬는 날이 생겼다고 한 번 알립니다").
     * @throws InvalidInputException 끝이 시작보다 앞선 날, 이름 30자 넘음, 100개 넘음(holidays)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, InvalidInputException::class)
    fun replaceHolidays(user: User, activityId: ActivityId, drafts: List<HolidayDraft>): HolidaysView {
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(activityId))
        if (drafts.size > Holiday.MAX_COUNT) throw InvalidInputException("요청 값이 올바르지 않습니다: holidays")
        val holidays = drafts.map { Holiday.create(it.id ?: UUID.randomUUID(), it.from, it.to, it.name) }
        val (before, after) = inTransaction {
            val before = activityService.lockForJoining(activityId)
            scheduleExceptionRepository.replaceHolidays(activityId, holidays, now())
            before to activityService.find(listOf(activityId), seoulNow()).getValue(activityId)
        }
        val today = LocalDate.now(SEOUL)
        val skipped = skippedDates(after.activity, today) - skippedDates(before, today)
        if (skipped.isNotEmpty()) {
            val first = skipped.min()
            notifyConfirmed(after, NotificationType.OCCURRENCE_SKIPPED, "${monthDay(first)}부터 쉬는 날이 생겼어요", mapOf())
        }
        return holidaysView(after.activity)
    }

    /**
     * 공휴일 불러오기: from부터 to까지(빼면 활동 기간, 기간을 모르면 오늘부터 1년)의 대한민국 공휴일을 쉬는 날 후보로. 저장하지 않는다.
     * @throws NotFoundException 없는 활동이거나 열리지 않을 때
     */
    @Throws(NotFoundException::class)
    fun holidayCandidates(
        activityId: ActivityId,
        from: LocalDate?,
        to: LocalDate?,
        viewer: User?,
    ): List<PublicHolidays.Day> {
        val activity = activityService.get(activityId, viewer).activity
        val start = from ?: activity.period.from?.date ?: LocalDate.now(SEOUL)
        val end = to ?: activity.period.to?.date ?: start.plusYears(1)
        if (end.isBefore(start) || ChronoUnit.DAYS.between(start, end) > MAX_CANDIDATE_DAYS) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: to")
        }
        return PublicHolidays.between(start, end)
    }

    /**
     * 반복 일정의 회차 하나를 고치거나 취소한다("이 일정만"). 이미 예외가 있으면 바꾼다. 취소하면 확정된 참가자에게 알린다(OCCURRENCE_CANCELLED).
     * @throws NotFoundException 없는 일정(SCHEDULE_NOT_FOUND)
     * @throws InvalidInputException 반복 일정의 회차가 아닌 날(date), 시각이 없는 일정의 시각(from · to), 끝이 시작보다 앞섬
     */
    @Throws(NotFoundException::class, ForbiddenException::class, InvalidInputException::class)
    fun changeOccurrence(
        user: User,
        scheduleId: ScheduleId,
        occurrenceChange: OccurrenceChange,
    ): List<OccurrenceChange> {
        val activityId = editableActivity(user, scheduleId)
        // 장소 정규화(docs/api/place.md "정규화"): 글자 주소만 있는 회차 장소에 좌표 · 짧은 꼴을 채운다(트랜잭션 밖)
        val change = occurrenceChange.copy(place = placeLocator.locate(occurrenceChange.place, withRegion = false))
        val view = inTransaction {
            val schedule = scheduleIn(activityService.lockForJoining(activityId), scheduleId)
            schedule.requireChangeable(change)
            scheduleExceptionRepository.saveChange(scheduleId, change, user.id, now())
            activityService.find(listOf(activityId), seoulNow()).getValue(activityId)
        }
        val schedule = scheduleIn(view.activity, scheduleId)
        if (change.cancelled) {
            notifyConfirmed(
                view,
                NotificationType.OCCURRENCE_CANCELLED,
                "${monthDay(change.date)} ${schedule.title} 일정이 취소됐어요",
                mapOf("scheduleId" to scheduleId.toString(), "date" to change.date.toString()),
            )
        }
        return schedule.exceptions.changes.values.sortedBy { it.date }
    }

    /**
     * 회차 예외를 지워 규칙대로 되돌린다. 없으면 그대로다.
     * @throws NotFoundException 없는 일정(SCHEDULE_NOT_FOUND)
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    fun restoreOccurrence(user: User, scheduleId: ScheduleId, date: LocalDate): List<OccurrenceChange> {
        val activityId = editableActivity(user, scheduleId)
        val view = inTransaction {
            activityService.lockForJoining(activityId)
            scheduleExceptionRepository.deleteChange(scheduleId, date)
            activityService.find(listOf(activityId), seoulNow()).getValue(activityId)
        }
        return scheduleIn(view.activity, scheduleId).exceptions.changes.values.sortedBy { it.date }
    }

    /**
     * "이 일정부터": 반복 일정을 date에서 둘로 나눈다. date부터의 회차 예외는 새 일정으로 옮긴다. 새 일정은 활동 응답에 보통 일정으로 나오고
     * 활동 고치기(PUT)로 시각 · 장소 · 요일을 바꾼다.
     * @return 새 일정의 id
     * @throws InvalidInputException 반복 일정의 첫 회차 뒤의 회차가 아닐 때(date)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, InvalidInputException::class)
    fun split(user: User, scheduleId: ScheduleId, date: LocalDate): ScheduleId = inTransaction {
        val (_, newId) = activityService.splitSchedule(user, scheduleId, date)
        scheduleExceptionRepository.moveChanges(scheduleId, newId, date)
        newId
    }

    /**
     * 반복이 아닌 일정 하나에 "보강" 표시를 붙이거나 뗀다.
     * @throws InvalidInputException 반복 일정일 때(repeat)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, InvalidInputException::class)
    fun setMakeup(user: User, scheduleId: ScheduleId, makeup: Boolean) {
        val activityId = editableActivity(user, scheduleId)
        inTransaction {
            val schedule = scheduleIn(activityService.lockForJoining(activityId), scheduleId)
            if (makeup && schedule.repeat != null) throw InvalidInputException("요청 값이 올바르지 않습니다: repeat")
            scheduleExceptionRepository.setMakeup(scheduleId, makeup, now())
        }
    }

    // 쉬는 날과, 쉬는 날과 겹치는 반복이 아닌 날짜 있는 일정
    private fun holidaysView(activity: Activity): HolidaysView {
        val holidays = activity.allSchedules().firstOrNull()?.exceptions?.holidays
            ?: scheduleExceptionRepository.findHolidays(activity.id)
        val overlaps = activity.allSchedules().filter { it.repeat == null && it.from != null }.mapNotNull { schedule ->
            val start = schedule.from!!.date
            val end = schedule.to?.date ?: start
            holidays.firstOrNull {
                !it.to.isBefore(start) && !it.from.isAfter(end)
            }?.let { HolidayOverlap(schedule, it) }
        }
        return HolidaysView(holidays, overlaps)
    }

    // 앞으로 92일 안에서 쉬는 날 때문에 빠지는 반복 회차의 날짜
    private fun skippedDates(activity: Activity, today: LocalDate): Set<LocalDate> = activity.allSchedules()
        .flatMap { it.holidayDates() }
        .filter { !it.isBefore(today) && it.isBefore(today.plusDays(NOTICE_DAYS)) }
        .toSet()

    // 일정이 딸린 활동의 id. 운영자이거나 activity.edit이 있어야 한다
    private fun editableActivity(user: User, scheduleId: ScheduleId): ActivityId {
        val activityId = activityService.findIdBySchedule(scheduleId) ?: throw scheduleNotFound(scheduleId)
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(activityId))
        return activityId
    }

    private fun scheduleIn(activity: Activity, scheduleId: ScheduleId): Schedule =
        activity.allSchedules().firstOrNull { it.id == scheduleId } ?: throw scheduleNotFound(scheduleId)

    // 확정된 앱 참여 신청자 모두에게 한 번씩(바깥 신청 활동에는 확정을 서버가 모르므로 보내지 않는다)
    private fun notifyConfirmed(view: ActivityView, type: NotificationType, text: String, data: Map<String, String>) {
        val name = view.activity.name
        val recipients: List<UserId> = participationService.confirmed(view.activity.id).map {
            it.applicant.applicant.userId
        }
        recipients.forEach {
            notificationService.notify(
                it,
                NotificationDraft(
                    type = type,
                    subject = name,
                    message = "$name $text",
                    pushTitle = name,
                    pushBody = text,
                    activityId = view.activity.id,
                    iconUrl = view.program.host?.logoUrl,
                    thumbnailUrl = view.program.program.cover?.url,
                    data = data,
                ),
            )
        }
    }

    private fun monthDay(date: LocalDate) = "${date.monthValue}월 ${date.dayOfMonth}일"

    private fun scheduleNotFound(scheduleId: ScheduleId) =
        NotFoundException("일정을 찾을 수 없습니다", "Schedule not found: $scheduleId", "SCHEDULE_NOT_FOUND")

    @Suppress("UNCHECKED_CAST")
    private fun <T> inTransaction(block: () -> T): T = transactionTemplate.execute { block() } as T

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private fun seoulNow() = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        const val NOTICE_DAYS = 92L
        const val MAX_CANDIDATE_DAYS = 3L * 366
    }
}

// 쉬는 날 하나의 요청: id는 고칠 때 응답의 id(빼면 새 것), to는 빼면 하루
data class HolidayDraft(val id: UUID?, val from: LocalDate, val to: LocalDate?, val name: String?)

// 쉬는 날과 겹치는 반복이 아닌 일정(그대로 둔다. 호스트에게 알려 준다)
data class HolidayOverlap(val schedule: Schedule, val holiday: Holiday)

data class HolidaysView(val holidays: List<Holiday>, val overlaps: List<HolidayOverlap>)
