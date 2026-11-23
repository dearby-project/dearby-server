package io.wid.dearby.domain.activity

import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

// 활동의 일정 하나(시안 ③·④의 일정 카드의 한 줄). 선발 과정(SELECTION)이나 활동 일정(ACTIVITY)에 속한다.
// 날짜가 정해졌으면 from(끝이 있으면 to까지), 정해지지 않았으면 글자 날짜 dateLabel("12월 중") 가운데 하나만 둔다
// (시안: 날짜 없이 dateLabel만 있는 일정은 날짜 미정 목록에 둔다). 끝이 있으면 시작과 끝의 시각은 둘 다 있거나 둘 다 없다
// (하루 종일이거나 시각이 있는 일정: 달력에 놓을 수 있는 두 가지뿐이다).
// statusOptions는 선발 단계에서 사용자가 남길 수 있는 결과의 선택지다. 선발 과정의 일정에만 둘 수 있고
// PASSED·FAILED 종류는 하나씩까지다(시안 ㉖: 통과 버튼은 그 단계의 PASSED 종류 상태로 기록한다).
// place는 오프라인 장소(활동의 장소와 같은 모양), onlineUrl은 온라인 모임 링크(활동의 링크와 같은 https 규칙)다. 둘 다 있어도 된다(함께 진행).
// repeat는 반복 규칙이다(없으면 한 번). 날짜가 정해진 활동 일정에만 두고 시작 날짜가 첫 회차다. 선발 과정의 일정은 하나가 단계
// 하나라(첫 회차가 끝나면 단계가 지난다) 반복하지 않는다.
// stage는 선발 단계를 따로 적은 활동(Activity.stages)에서 이 선발 일정이 어느 단계의 진행 일시인지 발표 예정일인지다.
// id는 활동을 고쳐도 그대로다. 불변이고 규칙은 init이 보므로 copy로도 어길 수 없다(#35)
data class Schedule(
    val id: ScheduleId,
    val phase: SchedulePhase,
    val title: String,
    val from: Moment?,
    val to: Moment?,
    val dateLabel: String?,
    val statusOptions: List<StatusOption>,
    val place: Place?,
    val onlineUrl: String?,
    val repeat: Repeat?,
    val stage: StageRef? = null, // 선발 단계를 적은 활동의 선발 일정이 가리키는 단계와 역할(진행 · 발표)
    // 쉬는 날 · 회차 예외 · 보강 표시(ScheduleExceptions). 활동 본문과 따로 저장하고 활동을 읽을 때 붙는다. 본문에서 만든 일정은 NONE이다
    val exceptions: ScheduleExceptions = ScheduleExceptions.NONE,
    // 그 항목만의 원문 링크(계약 02 "수집한 정보": 세션 상세 페이지 등). 자동 수집 반영만 쓰고 활동 본문에는 없다: 일정을 저장할 때 이 칸은
    // 건드리지 않고(ActivitySchedules.values에 없다) 읽을 때 붙는다. 없으면 null(화면은 활동의 출처 링크로 보낸다)
    val sourceUrl: String? = null,
) {
    init {
        requireValid(sourceUrl == null || Activity.isUrl(sourceUrl), "schedules.sourceUrl")
        requireValid(stage == null || phase == SchedulePhase.SELECTION, "schedules.stage")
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
        requireValid(onlineUrl == null || Activity.isUrl(onlineUrl), "schedules.onlineUrl")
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
    // 쉬는 날의 회차는 빠지고, 취소한 회차는 빠지고, 고친 회차는 고친 시각으로 나온다(Occurrence.change)
    fun occurrences(notBefore: LocalDate): Sequence<Occurrence> =
        startDates(notBefore.minusDays(days())).filter { !it.plusDays(days()).isBefore(notBefore) }
            .filter { exceptions.changes[it]?.cancelled != true }
            .map(::occurrenceOn)

    // occurrences와 같되 취소한 회차도 넣는다(두 번째 값이 true). 내 시간표가 취소한 회차를 지우지 않고 "취소됨"으로 보이는 데 쓴다
    // (계약 02 "취소된 일정과 항목은 지우지 않고 취소됐다고 표시합니다"). 취소한 회차의 시각은 일정 그대로다
    fun occurrencesWithCancelled(notBefore: LocalDate): Sequence<Pair<Occurrence, Boolean>> =
        startDates(notBefore.minusDays(days())).filter { !it.plusDays(days()).isBefore(notBefore) }
            .map { occurrenceOn(it) to (repeat != null && exceptions.changes[it]?.cancelled == true) }

    // 반복 일정의 회차가 시작하는 날인지(쉬는 날은 회차가 아니다, 취소한 회차는 회차다)
    fun startsOn(date: LocalDate): Boolean =
        repeat != null && startDates(date).dropWhile { it.isBefore(date) }.firstOrNull() == date

    /**
     * 회차 하나를 고치거나 취소할 수 있는지 본다(계약 "이 일정만"). 반복 일정의 회차여야 하고, 시각은 시각이 있는 일정에만, 끝 시각은 끝이 있는
     * 일정에만 바꾼다. 같은 날 끝나는 일정이면 끝이 시작보다 앞설 수 없다.
     * @throws io.wid.dearby.domain.InvalidInputException 어길 때(date, from, to)
     */
    fun requireChangeable(change: OccurrenceChange) {
        requireValid(startsOn(change.date), "date")
        val start = from!!
        requireValid(change.fromTime == null || start.time != null, "from")
        requireValid(change.toTime == null || (to != null && to.time != null), "to")
        if (to != null && days() == 0L && start.time != null) {
            val f = change.fromTime ?: start.time
            val t = change.toTime ?: to.time!!
            requireValid(!t.isBefore(f), "to")
        }
    }

    // 쉬는 날 때문에 빠진 회차의 시작 날짜(캘린더의 EXDATE). 쉬는 날마다 그 기간 안의 규칙 날짜다
    fun holidayDates(): List<LocalDate> {
        val start = from?.date ?: return emptyList()
        val rule = repeat ?: return emptyList()
        return exceptions.holidays.flatMap { holiday ->
            rule.dates(start, maxOf(start, holiday.from)).dropWhile { it.isBefore(holiday.from) }
                .takeWhile { !it.isAfter(holiday.to) }
                .filter { it !in rule.skipDates }.toList()
        }.distinct().sorted()
    }

    /**
     * "이 일정부터"(계약 "반복 일정"): date 앞까지의 반복(이 일정)과 date부터의 반복(newId의 새 일정) 둘로 나눈다. 회차 수(count)로 끝나는
     * 반복은 나눈 뒤 앞은 날짜(until)로, 뒤는 남은 회차 수로 끝난다. 건너뛸 날과 회차 예외는 날짜에 따라 둘로 나뉜다(예외는 저장소가 옮긴다).
     * @throws io.wid.dearby.domain.InvalidInputException 반복 일정의 첫 회차가 아닌 회차가 아닐 때(date)
     */
    fun splitAt(date: LocalDate, newId: ScheduleId): Pair<Schedule, Schedule> {
        val rule = repeat
        val start = from
        requireValid(rule != null && start != null && date.isAfter(start.date) && startsOn(date), "date")
        rule!!
        val before = rule.dates(start!!.date, start.date).takeWhile { it.isBefore(date) }.count()
        val head = copy(
            repeat = rule.copy(
                until = date.minusDays(1),
                count = null,
                skipDates = rule.skipDates.filter {
                    it.isBefore(date)
                },
            ),
            exceptions = exceptions.copy(changes = exceptions.changes.filterKeys { it.isBefore(date) }),
        )
        val tail = copy(
            id = newId,
            from = Moment(date, start.time),
            to = to?.let { Moment(date.plusDays(days()), it.time) },
            repeat = rule.copy(
                count = rule.count?.let {
                    it - before
                },
                skipDates = rule.skipDates.filter { !it.isBefore(date) },
            ),
            exceptions = exceptions.copy(
                changes = exceptions.changes.filterKeys {
                    !it.isBefore(date)
                },
                makeup = false,
            ),
        )
        return head to tail
    }

    // 마지막 회차(건너뛸 날은 뺀다). 끝없는 반복이면 null이다. 반복이 없으면 일정 그대로, 회차가 모두 빠졌으면 null이다
    private fun lastOccurrence(): Occurrence? {
        val start = from ?: return null
        val rule = repeat ?: return Occurrence(start, to)
        if (rule.until == null && rule.count == null) return null
        // until이면 그 앞 주기부터만 펼친다. 거기 회차가 모두 건너뛸 날이면 처음부터 다시 본다
        return sequenceOf(rule.until ?: start.date, start.date)
            .firstNotNullOfOrNull { startDates(it).lastOrNull() }
            ?.let(::occurrenceOn)
    }

    // 회차의 시작 날짜(건너뛸 날은 뺀다). 끝 날짜가 9999년을 넘는 회차부터는 내지 않는다(Moment의 연도 범위)
    private fun startDates(notBefore: LocalDate): Sequence<LocalDate> {
        val start = from?.date ?: return emptySequence()
        val dates = repeat?.let { rule ->
            rule.dates(start, notBefore).filter { it !in rule.skipDates && !exceptions.isHoliday(it) }
        } ?: sequenceOf(start)
        return dates.takeWhile { it.plusDays(days()).year <= Moment.MAX_YEAR }
    }

    // 시작에서 끝까지 며칠(끝이 없으면 0)
    private fun days(): Long = to?.let { ChronoUnit.DAYS.between(from!!.date, it.date) } ?: 0

    // 시작 날짜가 date인 회차: 시각과 길이는 첫 회차 그대로다
    // 고친 회차(OccurrenceChange)는 바꾼 시각으로
    private fun occurrenceOn(date: LocalDate): Occurrence {
        val change = exceptions.changes[date]?.takeIf { repeat != null && !it.cancelled }
        return Occurrence(
            Moment(date, change?.fromTime ?: from!!.time),
            to?.let { Moment(date.plusDays(days()), change?.toTime ?: it.time) },
            change,
        )
    }

    companion object {
        // 직접 개설 활동의 활동 기간(#118, docs/api/activity.md "활동 기간 자동 계산"): 날짜가 있는 활동 일정의 가장 이른 회차의 시작부터
        // 가장 늦은 회차의 끝(끝이 없으면 시작)까지. 끝없는 반복이 있으면 끝은 null이다. 그런 일정이 없으면 기간도 없다.
        // 견줄 때 시각을 모르면 시작은 그날 00:00, 끝은 그날 23:59로 본다(모집 상태와 같다)
        fun periodOf(schedules: List<Schedule>): MomentRange {
            val dated = schedules.filter { it.phase == SchedulePhase.ACTIVITY && it.from != null }
            val from = dated.mapNotNull { it.occurrences(it.from!!.date).firstOrNull()?.from }
                .minByOrNull { it.date.atTime(it.time ?: LocalTime.MIN) }
            val endless = dated.any { it.repeat != null && it.repeat.until == null && it.repeat.count == null }
            val to = if (endless) {
                null
            } else {
                dated.mapNotNull { schedule -> schedule.lastOccurrence()?.let { it.to ?: it.from } }
                    .maxByOrNull { it.date.atTime(it.time ?: LocalTime.MAX) }
            }
            return MomentRange(from, to)
        }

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
            place: Place?,
            onlineUrl: String?,
            repeat: Repeat?,
            stage: StageRef? = null,
        ) = Schedule(
            id = id,
            phase = phase,
            title = cleaned(title),
            from = from,
            to = to,
            dateLabel = dateLabel?.let(::cleaned)?.ifEmpty { null },
            statusOptions = statusOptions,
            place = place,
            onlineUrl = onlineUrl,
            // 매년의 날만 정했으면 달은 시작 날짜의 달로 적는다(위 init)
            repeat = repeat?.let {
                if (it.frequency == RepeatFrequency.YEARLY && it.month == null && it.hasDay) {
                    it.copy(month = from?.date?.monthValue)
                } else {
                    it
                }
            },
            stage = stage,
        )
    }
}

// 반복 일정의 회차 하나(응답의 occurrences, 내 활동의 다음 일정). to는 일정에 끝이 있을 때만 있다.
// change는 "이 일정만" 고친 회차의 예외(시각은 이미 from · to에 반영돼 있다). 고치지 않았으면 null
data class Occurrence(val from: Moment, val to: Moment?, val change: OccurrenceChange? = null)

// 일정이 속한 묶음(시안 ③·④ 일정 카드의 두 노드). DB(activity_schedules.phase)·JSON에 이름 그대로 쓴다
enum class SchedulePhase {
    SELECTION, // 선발 과정
    ACTIVITY, // 활동 일정
}
