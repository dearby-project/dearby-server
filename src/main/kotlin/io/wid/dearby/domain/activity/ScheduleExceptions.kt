package io.wid.dearby.domain.activity

import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

// 반복 일정의 예외(docs/api/activity.md "쉬는 날과 회차 예외", 계약 02 "반복 일정" · "쉬는 날과 보강").
// 활동 본문(PUT /v1/activities/{id})과 따로 저장하고(그 칸을 모르는 관리 화면이 지우지 않게) 활동을 읽을 때 일정마다 붙인다.
// - 쉬는 날(Holiday): 활동 전체에 하루나 기간. 모든 반복 일정이 그날 회차를 내지 않는다. 반복이 아닌 일정은 그대로 둔다
// - 회차 하나 고치기 · 취소(OccurrenceChange, 계약 "이 일정만"): 반복 일정의 그 회차만 시각 · 제목 · 장소 · 접속 링크를 바꾸거나 취소한다.
//   날짜는 옮기지 않는다(옮기려면 취소하고 보강을 하나 더한다)
// - 보강(makeup): 반복과 상관없는 일정 하나에 "보강" 표시
data class ScheduleExceptions(
    val holidays: List<Holiday> = emptyList(),
    val changes: Map<LocalDate, OccurrenceChange> = emptyMap(),
    val makeup: Boolean = false,
) {
    fun isHoliday(date: LocalDate): Boolean = holidays.any { it.contains(date) }

    companion object {
        val NONE = ScheduleExceptions()
    }
}

typealias HolidayId = UUID

// 쉬는 날 하나: from부터 to까지(그날 포함). 이름은 선택("추석 연휴", "방학")
data class Holiday(val id: HolidayId, val from: LocalDate, val to: LocalDate, val name: String?) {
    init {
        requireValid(!to.isBefore(from), "holidays.to")
        requireValid(from.year in Moment.MIN_YEAR..Moment.MAX_YEAR && to.year <= Moment.MAX_YEAR, "holidays.from")
        requireValid(name == null || isOneLine(name, NAME_MAX_LENGTH), "holidays.name")
    }

    fun contains(date: LocalDate): Boolean = !date.isBefore(from) && !date.isAfter(to)

    companion object {
        const val NAME_MAX_LENGTH = 30 // activity_holidays.name
        const val MAX_COUNT = 100

        fun create(id: HolidayId, from: LocalDate, to: LocalDate?, name: String?) =
            Holiday(id, from, to ?: from, name?.let(::cleaned)?.ifEmpty { null })
    }
}

// 회차 하나의 예외: 취소했거나, 바꾼 값(null이면 그 칸은 일정 그대로)이다. 시각은 시각이 있는 일정에만, 끝 시각은 끝이 있는 일정에만 바꾼다
data class OccurrenceChange(
    val date: LocalDate,
    val cancelled: Boolean,
    val title: String? = null,
    val fromTime: LocalTime? = null,
    val toTime: LocalTime? = null,
    val place: Place? = null,
    val onlineUrl: String? = null,
) {
    init {
        requireValid(title == null || isOneLine(title, Schedule.TITLE_MAX_LENGTH), "title")
        requireValid(onlineUrl == null || Activity.isUrl(onlineUrl), "onlineUrl")
        requireValid(fromTime?.let { it.second == 0 && it.nano == 0 } ?: true, "from")
        requireValid(toTime?.let { it.second == 0 && it.nano == 0 } ?: true, "to")
        requireValid(
            !cancelled || (title == null && fromTime == null && toTime == null && place == null && onlineUrl == null),
            "cancelled",
        )
    }

    companion object {
        fun create(
            date: LocalDate,
            cancelled: Boolean,
            title: String?,
            fromTime: LocalTime?,
            toTime: LocalTime?,
            place: Place?,
            onlineUrl: String?,
        ) = OccurrenceChange(
            date,
            cancelled,
            title?.let(::cleaned)?.ifEmpty {
                null
            },
            fromTime,
            toTime,
            place,
            onlineUrl,
        )
    }
}

// 일정마다 쉬는 날 · 회차 예외 · 보강 표시를 붙인 활동(저장소가 읽을 때 붙인다, ScheduleExceptions).
// 쉬는 날은 활동 전체의 것이라 모든 일정에 같은 목록이 붙는다(반복 일정만 쓴다)
fun Activity.withExceptions(
    holidays: List<Holiday>,
    changes: Map<ScheduleId, Map<java.time.LocalDate, OccurrenceChange>>,
    makeups: Set<ScheduleId>,
): Activity = copy(
    scheduleGroups = scheduleGroups.map { group ->
        group.copy(
            schedules = group.schedules.map {
                it.copy(exceptions = ScheduleExceptions(holidays, changes[it.id].orEmpty(), it.id in makeups))
            },
        )
    },
)

/**
 * 반복 일정 하나를 date에서 둘로 나눈 활동("이 일정부터"): 앞은 그 일정(date 앞까지), 뒤는 같은 그룹의 바로 다음 자리에 새 일정(newId)이다.
 * @throws io.wid.dearby.domain.InvalidInputException 그 일정의 회차가 아닐 때(date)
 */
fun Activity.splitSchedule(scheduleId: ScheduleId, date: java.time.LocalDate, newId: ScheduleId): Activity = copy(
    scheduleGroups = scheduleGroups.map { group ->
        group.copy(
            schedules = group.schedules.flatMap {
                if (it.id == scheduleId) it.splitAt(date, newId).toList() else listOf(it)
            },
        )
    },
)
