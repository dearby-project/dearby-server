package io.wid.dearby.adaptor.web.v1.activities

import io.wid.dearby.application.schedulechange.HolidayDraft
import io.wid.dearby.application.schedulechange.HolidaysView
import io.wid.dearby.application.schedulechange.ScheduleChangeService
import io.wid.dearby.domain.activity.Holiday
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.OccurrenceChange
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

// 쉬는 날과 반복 회차 예외(docs/api/activity.md "쉬는 날과 회차 예외"). 활동 본문과 따로 된 주소다(그 칸을 모르는 관리 화면이 지우지 않게)
@RestController
@RequestMapping("/v1")
class ScheduleChangeController(private val scheduleChangeService: ScheduleChangeService) {

    @PermitAll
    @GetMapping("/activities/{id}/holidays")
    fun holidays(@PathVariable("id") id: UUID, user: User?) =
        HolidaysResponse.from(scheduleChangeService.holidays(id, user))

    // 쉬는 날을 통째로 바꾸기(activity.edit)
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/activities/{id}/holidays")
    fun replaceHolidays(@PathVariable("id") id: UUID, @Valid @RequestBody request: HolidaysRequest, user: User) =
        HolidaysResponse.from(
            scheduleChangeService.replaceHolidays(
                user,
                id,
                request.holidays.map { HolidayDraft(it.id, it.from, it.to, it.name) },
            ),
        )

    // 공휴일 불러오기: 저장하지 않는 후보
    @PermitAll
    @GetMapping("/activities/{id}/holiday-candidates")
    fun candidates(
        @PathVariable("id") id: UUID,
        @RequestParam("from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam("to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
        user: User?,
    ): HolidayCandidatesResponse {
        val items = scheduleChangeService.holidayCandidates(id, from, to, user)
            .map { HolidayCandidateResponse(it.date, it.name) }
        return HolidayCandidatesResponse(items)
    }

    // 회차 하나 고치기 · 취소("이 일정만"). 200과 그 일정의 회차 예외 모두
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/schedules/{scheduleId}/exceptions")
    fun change(@PathVariable scheduleId: UUID, @Valid @RequestBody request: OccurrenceChangeRequest, user: User) =
        OccurrenceChangeListResponse(
            scheduleChangeService.changeOccurrence(user, scheduleId, request.toChange())
                .map { OccurrenceChangeResponse.from(it, linkVisible = true) }, // 고칠 수 있는 사람만 받는다
        )

    // 회차 예외 지우기(규칙대로 되돌리기)
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @DeleteMapping("/schedules/{scheduleId}/exceptions")
    fun restore(
        @PathVariable scheduleId: UUID,
        @RequestParam("date") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) date: LocalDate,
        user: User,
    ) = OccurrenceChangeListResponse(
        scheduleChangeService.restoreOccurrence(user, scheduleId, date)
            .map { OccurrenceChangeResponse.from(it, linkVisible = true) },
    )

    // "이 일정부터": date에서 둘로 나눈다. 200과 새 일정의 id
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PostMapping("/schedules/{scheduleId}/splits")
    fun split(@PathVariable scheduleId: UUID, @RequestBody request: SplitRequest, user: User) =
        SplitResponse(scheduleId, scheduleChangeService.split(user, scheduleId, request.date))

    // 보강 표시
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/schedules/{scheduleId}/makeup")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun makeup(@PathVariable scheduleId: UUID, user: User) = scheduleChangeService.setMakeup(user, scheduleId, true)

    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @DeleteMapping("/schedules/{scheduleId}/makeup")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun unmakeup(@PathVariable scheduleId: UUID, user: User) = scheduleChangeService.setMakeup(user, scheduleId, false)
}

data class HolidaysRequest(@field:Valid @field:Size(max = Holiday.MAX_COUNT) val holidays: List<HolidayRequest>)

data class HolidayRequest(
    val id: UUID? = null,
    val from: LocalDate,
    val to: LocalDate? = null,
    @field:Size(max = Holiday.NAME_MAX_LENGTH) val name: String? = null,
)

data class HolidaysResponse(val holidays: List<HolidayResponse>, val overlaps: List<HolidayOverlapResponse>) {
    companion object {
        fun from(view: HolidaysView) = HolidaysResponse(
            view.holidays.map { HolidayResponse(it.id, it.from, it.to, it.name) },
            view.overlaps.map {
                HolidayOverlapResponse(it.schedule.id, it.schedule.title, it.schedule.from!!.date, it.holiday.id)
            },
        )
    }
}

data class HolidayResponse(val id: UUID, val from: LocalDate, val to: LocalDate, val name: String?)

// 쉬는 날과 겹치는 반복이 아닌 일정(그대로 남는다, 호스트에게 알려 준다)
data class HolidayOverlapResponse(val scheduleId: UUID, val title: String, val date: LocalDate, val holidayId: UUID)

data class HolidayCandidateResponse(val date: LocalDate, val name: String)

data class HolidayCandidatesResponse(val items: List<HolidayCandidateResponse>)

// 회차 하나의 예외. date는 그 회차의 원래 시작 날짜. cancelled면 다른 칸은 비운다. 시각은 "HH:mm"(시각이 있는 일정만)
data class OccurrenceChangeRequest(
    val date: LocalDate,
    val cancelled: Boolean = false,
    @field:Size(max = Schedule.TITLE_MAX_LENGTH) val title: String? = null,
    @field:Pattern(regexp = Moment.TIME_PATTERN) val fromTime: String? = null,
    @field:Pattern(regexp = Moment.TIME_PATTERN) val toTime: String? = null,
    @field:Valid val place: PlaceRequest? = null,
    val onlineUrl: String? = null,
) {
    fun toChange() = OccurrenceChange.create(
        date,
        cancelled,
        title,
        fromTime?.let(LocalTime::parse),
        toTime?.let(LocalTime::parse),
        place?.toPlace(),
        onlineUrl,
    )
}

data class OccurrenceChangeListResponse(val exceptions: List<OccurrenceChangeResponse>)

data class SplitRequest(val date: LocalDate)

data class SplitResponse(val scheduleId: UUID, val newScheduleId: UUID)
