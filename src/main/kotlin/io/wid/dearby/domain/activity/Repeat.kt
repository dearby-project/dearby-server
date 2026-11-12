package io.wid.dearby.domain.activity

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

// 일정의 반복 규칙(시안 ㉙-c5~c8, docs/api/activity.md "반복"). 칸마다 RFC 5545 RRULE의 한 부분(FREQ · INTERVAL · BYDAY ·
// BYMONTHDAY · BYMONTH · UNTIL · COUNT)에 그대로 옮겨지고 건너뛸 날은 EXDATE의 날짜 부분이다. 문자열은 피드(#105)가 만든다.
// 날짜는 일정처럼 한국 시각(Asia/Seoul)의 달력 날짜다. 한국은 일광 절약 시간이 없어 회차는 날짜만 옮기고 시각은 그대로 둔다.
// 첫 회차는 일정의 시작 날짜(start)이고 그 날짜가 규칙에 맞아야 한다(Schedule이 본다. RFC가 맞지 않는 DTSTART를 정하지 않아서다).
// 비운 칸은 시작 날짜를 따른다: 매주의 요일(weekdays), 매월·매년의 날(monthDay·nth), 매년의 달(month). RRULE에서 BY…를 빼는 것과 같다.
// 주는 일요일부터 센다(WKST=SU): 2주마다 일·월이 같은 주에 들어 시안의 요일 순서(일~토)와 맞는다
data class Repeat(
    val frequency: RepeatFrequency,
    val interval: Int,
    val weekdays: List<DayOfWeek>, // 매주만. 일요일부터 차례로
    val monthDay: Int?, // 매월·매년: 그달의 날(1~31). 없는 달은 건너뛴다(31일은 31일이 있는 달에만)
    val nth: Int?, // 매월·매년: n째 주(1~4, 마지막 주는 -1). nthWeekday와 함께 둔다
    val nthWeekday: DayOfWeek?,
    val month: Int?, // 매년만: 달(1~12)
    val until: LocalDate?, // 이 날까지(그날 포함). count와 함께 둘 수 없다
    val count: Int?, // 회차 수. 건너뛸 날을 빼기 전에 센다(RFC의 COUNT와 EXDATE)
    val skipDates: List<LocalDate>, // 건너뛸 날. 회차가 아닌 날도 둘 수 있다(공휴일·시간표의 쉬는 날). 이른 순서로
) {
    init {
        requireValid(interval in 1..MAX_INTERVAL, "schedules.repeat.interval")
        requireValid(
            (frequency == RepeatFrequency.WEEKLY || weekdays.isEmpty()) && isDistinct(weekdays),
            "schedules.repeat.weekdays",
        )
        val byMonth = frequency == RepeatFrequency.MONTHLY || frequency == RepeatFrequency.YEARLY
        requireValid(
            (byMonth || (monthDay == null && nth == null)) &&
                (monthDay == null || nth == null) &&
                (monthDay == null || monthDay in 1..MAX_MONTH_DAY) &&
                (nth == null || nth in NTH_VALUES) &&
                ((nth == null) == (nthWeekday == null)),
            "schedules.repeat.monthly",
        )
        requireValid(
            (frequency == RepeatFrequency.YEARLY || month == null) && (month == null || month in 1..MONTH_COUNT),
            "schedules.repeat.month",
        )
        requireValid(until == null || count == null, "schedules.repeat.until, schedules.repeat.count")
        requireValid(count == null || count in 1..MAX_COUNT, "schedules.repeat.count")
        requireValid(
            skipDates.size <= MAX_SKIP_DATE_COUNT && skipDates == skipDates.distinct().sorted(),
            "schedules.repeat.skipDates",
        )
    }

    // 매월·매년의 날(날짜나 n째 주 요일)을 정했는지
    val hasDay: Boolean get() = monthDay != null || nth != null

    // start가 이 규칙의 첫 회차가 될 수 있는지: start가 든 주기(주·달·해)의 회차에 start가 있다
    fun matches(start: LocalDate): Boolean = start in candidates(periodStart(start), start)

    // 회차의 날짜를 이른 순서로. 건너뛸 날도 내고(count를 세려면) until·count에서 멈춘다. 끝이 없으면 9999년에서 멈춘다.
    // count가 없으면 notBefore 바로 앞 주기부터 센다(오래된 매일 반복을 처음부터 펼치지 않게). 그 앞의 날도 낼 수 있다
    fun dates(start: LocalDate, notBefore: LocalDate): Sequence<LocalDate> = sequence {
        val unit = frequency.unit
        val anchor = periodStart(start)
        var period = if (count == null) maxOf(0L, unit.between(anchor, notBefore) / interval - 1) else 0L
        var produced = 0
        while (true) {
            val periodStart = anchor.plus(period * interval, unit)
            if (periodStart.year > Moment.MAX_YEAR) return@sequence
            for (date in candidates(periodStart, start)) {
                if (date < start) continue
                if (until != null && date > until) return@sequence
                if (count != null && produced >= count) return@sequence
                produced++
                yield(date)
            }
            period++
        }
    }

    // 주기의 첫날: 매일은 그날, 매주는 그 주의 일요일, 매월은 1일, 매년은 1월 1일
    private fun periodStart(date: LocalDate): LocalDate = when (frequency) {
        RepeatFrequency.DAILY -> date
        RepeatFrequency.WEEKLY -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
        RepeatFrequency.MONTHLY -> date.withDayOfMonth(1)
        RepeatFrequency.YEARLY -> date.withDayOfYear(1)
    }

    // 주기 하나의 회차 날짜(이른 순서). 비운 칸은 start를 따른다
    private fun candidates(periodStart: LocalDate, start: LocalDate): List<LocalDate> = when (frequency) {
        RepeatFrequency.DAILY -> listOf(periodStart)

        RepeatFrequency.WEEKLY -> weekdays.ifEmpty { listOf(start.dayOfWeek) }
            .map { periodStart.with(TemporalAdjusters.nextOrSame(it)) }

        RepeatFrequency.MONTHLY -> listOfNotNull(dayIn(YearMonth.from(periodStart), start))

        RepeatFrequency.YEARLY -> listOfNotNull(dayIn(YearMonth.of(periodStart.year, month ?: start.monthValue), start))
    }

    // 그달의 회차 날: n째 주 요일이나 날(없는 날이면 null: 2월 30일, 평년의 2월 29일)
    private fun dayIn(yearMonth: YearMonth, start: LocalDate): LocalDate? {
        if (nth != null && nthWeekday != null) {
            return yearMonth.atDay(1).with(TemporalAdjusters.dayOfWeekInMonth(nth, nthWeekday))
        }
        val day = monthDay ?: start.dayOfMonth
        return if (day <= yearMonth.lengthOfMonth()) yearMonth.atDay(day) else null
    }

    companion object {
        // 요청 DTO의 형식 검사도 이 값을 쓴다(인가보다 먼저 400)
        const val MAX_INTERVAL = 99
        const val MAX_COUNT = 999
        const val MAX_SKIP_DATE_COUNT = 100
        const val MAX_MONTH_DAY = 31
        const val MONTH_COUNT = 12

        private val NTH_VALUES = setOf(1, 2, 3, 4, -1)

        // 요일은 일요일부터 차례로, 건너뛸 날은 이른 순서로 정리한 규칙
        fun create(
            frequency: RepeatFrequency,
            interval: Int,
            weekdays: List<DayOfWeek>,
            monthDay: Int?,
            nth: Int?,
            nthWeekday: DayOfWeek?,
            month: Int?,
            until: LocalDate?,
            count: Int?,
            skipDates: List<LocalDate>,
        ) = Repeat(
            frequency = frequency,
            interval = interval,
            weekdays = weekdays.sortedBy { it.value % DayOfWeek.entries.size },
            monthDay = monthDay,
            nth = nth,
            nthWeekday = nthWeekday,
            month = month,
            until = until,
            count = count,
            skipDates = skipDates.distinct().sorted(),
        )
    }
}

// 반복의 빈도. DB(activity_schedules.repeat_frequency)·JSON에 이름 그대로 쓰고 RRULE의 FREQ와 같다
enum class RepeatFrequency(val unit: ChronoUnit) {
    DAILY(ChronoUnit.DAYS),
    WEEKLY(ChronoUnit.WEEKS),
    MONTHLY(ChronoUnit.MONTHS),
    YEARLY(ChronoUnit.YEARS),
}
