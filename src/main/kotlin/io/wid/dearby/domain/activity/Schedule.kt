package io.wid.dearby.domain.activity

import java.time.LocalDate
import java.time.temporal.ChronoUnit

// 활동의 일정 하나(시안 ③·④의 일정 카드의 한 줄). 선발 과정(SELECTION)이나 활동 일정(ACTIVITY)에 속한다.
// 날짜가 정해졌으면 from(끝이 있으면 to까지), 정해지지 않았으면 글자 날짜 dateLabel("12월 중") 가운데 하나만 둔다
// (시안: 날짜 없이 dateLabel만 있는 일정은 날짜 미정 목록에 둔다). 끝이 있으면 시작과 끝의 시각은 둘 다 있거나 둘 다 없다
// (하루 종일이거나 시각이 있는 일정: 달력에 놓을 수 있는 두 가지뿐이다).
// statusOptions는 선발 단계에서 사용자가 남길 수 있는 결과의 선택지다. 선발 과정의 일정에만 둘 수 있고
// PASSED·FAILED 종류는 하나씩까지다(시안 ㉖: 통과 버튼은 그 단계의 PASSED 종류 상태로 기록한다).
// repeat는 반복 규칙이다(없으면 한 번). 날짜가 정해진 활동 일정에만 두고 시작 날짜가 첫 회차다. 선발 과정의 일정은 하나가 단계
// 하나라(첫 회차가 끝나면 단계가 지난다) 반복하지 않는다.
// id는 활동을 고쳐도 그대로다. 불변이고 규칙은 init이 보므로 copy로도 어길 수 없다(#35)
data class Schedule(
    val id: ScheduleId,
    val phase: SchedulePhase,
    val title: String,
    val from: Moment?,
    val to: Moment?,
    val dateLabel: String?,
    val statusOptions: List<StatusOption>,
    val repeat: Repeat?,
) {
    init {
        requireValid(isOneLine(title, TITLE_MAX_LENGTH), "schedules.title")
        requireValid(dateLabel == null || isOneLine(dateLabel, DATE_LABEL_MAX_LENGTH), "schedules.dateLabel")
        requireValid((from == null) != (dateLabel == null), "schedules.from, schedules.dateLabel")
        requireValid(to == null || (from != null && !to.isBefore(from)), "schedules.to")
        requireValid(to == null || (from?.time == null) == (to.time == null), "schedules.from.time, schedules.to.time")
        requireValid(
            statusOptions.size <= MAX_STATUS_OPTION_COUNT &&
                (phase == SchedulePhase.SELECTION || statusOptions.isEmpty()) &&
                SINGLE_KINDS.all { kind -> statusOptions.count { it.kind == kind } <= 1 },
            "schedules.statusOptions",
        )
        if (repeat != null) {
            requireValid(phase == SchedulePhase.ACTIVITY, "schedules.repeat, schedules.phase")
            requireValid(from != null && repeat.matches(from.date), "schedules.repeat")
            requireValid(repeat.until == null || from == null || repeat.until >= from.date, "schedules.repeat.until")
            requireValid(
                from == null || repeat.skipDates.all { it >= from.date && it.year <= Moment.MAX_YEAR },
                "schedules.repeat.skipDates",
            )
            // 매년의 날을 정했으면 달도 적는다(RRULE의 YEARLY에서 BYMONTH가 없으면 BYMONTHDAY·BYDAY가 모든 달·해 전체로 풀린다)
            requireValid(
                repeat.frequency != RepeatFrequency.YEARLY || !repeat.hasDay || repeat.month != null,
                "schedules.repeat.month",
            )
        }
    }

    // 회차를 이른 순서로(건너뛸 날은 뺀다): 날짜만 옮기고 시각과 길이(from에서 to까지 며칠)는 첫 회차 그대로다.
    // 끝(to가 없으면 시작)의 날짜가 notBefore 이후인 회차만, 곧 그날 끝나지 않은 회차부터 낸다. 반복이 없으면 일정 하나다
    fun occurrences(notBefore: LocalDate): Sequence<Occurrence> {
        val start = from ?: return emptySequence()
        val days = to?.let { ChronoUnit.DAYS.between(start.date, it.date) } ?: 0
        val dates = repeat?.let { rule ->
            rule.dates(start.date, notBefore.minusDays(days)).filter { it !in rule.skipDates }
        } ?: sequenceOf(start.date)
        return dates.filter { !it.plusDays(days).isBefore(notBefore) }.map { date ->
            Occurrence(Moment(date, start.time), to?.let { Moment(date.plusDays(days), it.time) })
        }
    }

    companion object {
        // 요청 DTO의 형식 검사도 이 값을 쓴다(인가보다 먼저 400)
        const val TITLE_MAX_LENGTH = 100 // activity_schedules.title
        const val DATE_LABEL_MAX_LENGTH = 30 // activity_schedules.date_label
        const val MAX_STATUS_OPTION_COUNT = 10

        // 한 단계에 하나씩만 둘 수 있는 종류
        private val SINGLE_KINDS = listOf(StatusKind.PASSED, StatusKind.FAILED)

        // 제목과 글자 날짜를 정리한 일정(NFC, 앞뒤 공백. 글자 날짜가 비면 없는 것으로). id는 application이 정한다:
        // 고치는 일정은 그 일정의 id, 새 일정은 새 id
        fun create(
            id: ScheduleId,
            phase: SchedulePhase,
            title: String,
            from: Moment?,
            to: Moment?,
            dateLabel: String?,
            statusOptions: List<StatusOption>,
            repeat: Repeat?,
        ) = Schedule(
            id = id,
            phase = phase,
            title = cleaned(title),
            from = from,
            to = to,
            dateLabel = dateLabel?.let(::cleaned)?.ifEmpty { null },
            statusOptions = statusOptions,
            // 매년의 날만 정했으면 달은 시작 날짜의 달로 적는다(위 init)
            repeat = repeat?.let {
                if (it.frequency == RepeatFrequency.YEARLY && it.month == null && it.hasDay) {
                    it.copy(month = from?.date?.monthValue)
                } else {
                    it
                }
            },
        )
    }
}

// 반복 일정의 회차 하나(응답의 occurrences, 내 활동의 다음 일정). to는 일정에 끝이 있을 때만 있다
data class Occurrence(val from: Moment, val to: Moment?)

// 일정이 속한 묶음(시안 ③·④ 일정 카드의 두 노드). DB(activity_schedules.phase)·JSON에 이름 그대로 쓴다
enum class SchedulePhase {
    SELECTION, // 선발 과정
    ACTIVITY, // 활동 일정
}
