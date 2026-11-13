package io.wid.dearby.application.legacyimport

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.Repeat
import io.wid.dearby.domain.activity.RepeatFrequency
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.cleaned
import io.wid.dearby.domain.activity.isOneLine
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.UUID

// 옛 활동 한 건을 새 활동의 칸으로 옮긴다(#238, 대응 표는 docs/import-legacy.md "활동"). DB를 보지 않는다.
// 옮기지 못한 것은 버리지 않고 notes에 적어 결과 파일에 남긴다
internal object LegacyActivityMapping {

    class Mapped(
        val recruitment: MomentRange,
        val period: MomentRange,
        val place: Place?,
        val applyUrl: String?,
        val officialUrl: String?,
        val eligibility: List<String>,
        val preferredEligibility: List<String>,
        val fee: String?,
        val schedules: List<Schedule>,
        val notes: List<String>,
    )

    fun map(activity: LegacyActivity): Mapped {
        val notes = mutableListOf<String>()
        val live = activity.schedules.filterNot { it.curatedDeleted }
        val application = slot(live, "APPLICATION", notes)
        val running = slot(live, "ACTIVITY", notes)
        val (eligibility, preferred) = eligibility(activity.audience, notes)
        val sessions = live.sumOf { it.sessionCount }
        if (sessions > 0) notes += "시간표 세션 ${sessions}개"
        return Mapped(
            recruitment = range(application, "모집 기간", notes),
            period = range(running, "활동 기간", notes),
            place = place(activity, running, notes),
            applyUrl = url(activity.applicationUrl, "신청 링크", notes),
            officialUrl = url(activity.officialUrl, "공식 안내", notes),
            eligibility = eligibility,
            preferredEligibility = preferred,
            fee = activity.cost?.let(::cleaned)?.takeIf { it.isNotEmpty() }?.let {
                it.takeIf { isOneLine(it, Activity.FEE_MAX_LENGTH) } ?: null.also { notes += "참여비가 길어 옮기지 않음" }
            },
            schedules = schedules(live.filter { it.slot == null }, notes),
            notes = notes,
        )
    }

    private fun slot(schedules: List<LegacySchedule>, name: String, notes: MutableList<String>): LegacySchedule? {
        val found = schedules.filter { it.slot == name }
        if (found.size > 1) notes += "$name 일정이 ${found.size}개라 첫째만 씀"
        return found.firstOrNull()
    }

    // 모집 기간 · 활동 기간. 옛 DB는 날짜만 아는 시작을 00:00으로 넣었으므로 자정은 시각을 모르는 것으로 옮긴다
    // (끝의 23:59는 그대로 둔다: 새 모델도 마감 시각으로 쓴다). 반복 규칙과 글자 날짜는 기간에 둘 자리가 없다
    private fun range(schedule: LegacySchedule?, name: String, notes: MutableList<String>): MomentRange {
        if (schedule == null) return MomentRange.UNKNOWN
        val (from, to) = moments(schedule)
        val range = MomentRange(from?.let(::withoutMidnight), to?.let(::withoutMidnight))
        if (range == MomentRange.UNKNOWN && !schedule.dateLabel.isNullOrBlank()) {
            notes += "$name 글자 날짜 \"${schedule.dateLabel}\""
        }
        if (schedule.recurrence != null) notes += "$name 반복 규칙 ${schedule.recurrence}"
        if (range.endsBeforeStart()) {
            notes += "$name 끝이 시작보다 앞서 끝을 뺌"
            return range.copy(to = null)
        }
        return range
    }

    private fun moments(schedule: LegacySchedule): Pair<Moment?, Moment?> = when (schedule.timeType) {
        "ALL_DAY" -> schedule.startDate?.let { Moment(it, null) } to
            schedule.endDateExclusive?.let { Moment(it.minusDays(1), null) }

        "TIMED" -> schedule.startAt?.let(::moment) to schedule.endAt?.let(::moment)

        else -> null to null
    }

    private fun moment(at: LocalDateTime) = Moment(at.toLocalDate(), at.toLocalTime().truncatedTo(ChronoUnit.MINUTES))

    private fun withoutMidnight(moment: Moment) = if (moment.time ==
        LocalTime.MIDNIGHT
    ) {
        moment.copy(time = null)
    } else {
        moment
    }

    // 활동 기간 일정에 구조화한 주소가 있으면 그것을, 없으면 location 글을 장소 이름으로 쓴다.
    // 짧은 꼴은 주소의 앞 두 낱말("서울 강남구")이고 location이 "온라인"이면 "온라인"이다
    private fun place(activity: LegacyActivity, running: LegacySchedule?, notes: MutableList<String>): Place? {
        if (running?.address != null || running?.placeName != null) {
            val short = running.address?.trim()?.split(Regex("\\s+"))?.takeIf {
                it.size >= 2
            }?.take(2)?.joinToString(" ")
            return orNote("장소", notes) {
                Place.create(running.placeName, running.address, short, running.lat, running.lng)
            }
        }
        val location = activity.location?.let(::cleaned)?.takeIf { it.isNotEmpty() } ?: return null
        return orNote("장소", notes) { Place.create(location, null, location.takeIf { it == ONLINE }, null, null) }
    }

    private fun url(value: String?, name: String, notes: MutableList<String>): String? = when {
        value.isNullOrBlank() -> null
        Activity.isUrl(value) -> value
        else -> null.also { notes += "$name 주소를 옮기지 않음(https가 아니거나 김): $value" }
    }

    // 대상 글(audience)을 자격 줄로 나눈다: 문장으로 나누고 "우대:"로 시작하는 문장은 우대 조건으로, 문장 안에서는 괄호 밖 쉼표로 나눈다.
    // "…하며, …"처럼 이어지는 말은 나누지 않는다. 줄이 규칙(100자 · 20줄)을 넘으면 억지로 자르지 않고 옮기지 않는다
    private fun eligibility(audience: String?, notes: MutableList<String>): Pair<List<String>, List<String>> {
        val text = audience?.let(::cleaned)?.takeIf { it.isNotEmpty() } ?: return emptyList<String>() to emptyList()
        val required = mutableListOf<String>()
        val preferred = mutableListOf<String>()
        text.split(SENTENCE_END).map { it.trim().removeSuffix(".") }.filter { it.isNotEmpty() }.forEach { sentence ->
            // "우대:" 뒤의 문장은 모두 우대 조건이다
            val preferredPart = PREFERRED.find(sentence)
            when {
                preferredPart != null -> preferred += clauses(sentence.substring(preferredPart.range.last + 1))
                preferred.isNotEmpty() -> preferred += clauses(sentence)
                else -> required += clauses(sentence)
            }
        }
        val fits = listOf(required, preferred).all { lines ->
            lines.size <= Activity.MAX_ELIGIBILITY_COUNT && lines.all { isOneLine(it, Activity.ELIGIBILITY_MAX_LENGTH) }
        }
        if (!fits) {
            notes += "대상 글을 자격 줄로 나누지 못해 옮기지 않음"
            return emptyList<String>() to emptyList()
        }
        return required to preferred
    }

    private fun clauses(sentence: String): List<String> {
        val pieces = mutableListOf(StringBuilder())
        var depth = 0
        sentence.forEachIndexed { index, char ->
            when {
                char in OPENING -> depth++
                char in CLOSING && depth > 0 -> depth--
            }
            val splits = char == ',' && depth == 0 && sentence.getOrNull(index + 1) == ' ' &&
                CONNECTIVES.none { pieces.last().endsWith(it) }
            if (splits) pieces += StringBuilder() else pieces.last().append(char)
        }
        return pieces.map { it.toString().trim() }.filter { it.isNotEmpty() }
    }

    // 세부 일정(슬롯 없음). 규칙에 맞지 않는 일정은 그 일정만 빼고 적는다
    private fun schedules(legacy: List<LegacySchedule>, notes: MutableList<String>): List<Schedule> {
        val mapped = legacy.mapNotNull { orNote("일정 \"${it.title}\"", notes) { schedule(it, notes) } }
        if (mapped.size > Activity.MAX_SCHEDULE_COUNT) {
            notes += "일정이 ${mapped.size}개라 앞의 ${Activity.MAX_SCHEDULE_COUNT}개만 옮김"
        }
        return mapped.take(Activity.MAX_SCHEDULE_COUNT)
    }

    private fun schedule(legacy: LegacySchedule, notes: MutableList<String>): Schedule {
        val phase = SchedulePhase.entries.find { it.name == legacy.phase }
            ?: if (legacy.kind == "EVENT") SchedulePhase.ACTIVITY else SchedulePhase.SELECTION
        val (from, to) = scheduleMoments(legacy)
        val repeat = legacy.recurrence?.let { rule ->
            repeat(rule)?.takeIf { phase == SchedulePhase.ACTIVITY && from != null && it.matches(from.date) }
                ?: null.also { notes += "일정 \"${legacy.title}\"의 반복 규칙 $rule" }
        }
        return Schedule.create(
            id = UUID.randomUUID(),
            phase = phase,
            title = legacy.title.replace(WHITESPACE, " "), // 제목에 든 탭 · 줄바꿈은 빈칸으로
            from = from,
            to = to,
            dateLabel = legacy.dateLabel.takeIf { from == null },
            statusOptions = emptyList(),
            place = null, // 옛 세부 일정에는 장소 · 온라인 링크가 없었다
            onlineUrl = null,
            repeat = repeat,
        )
    }

    // 일정의 시작과 끝. 끝만 아는 마감은 그때를 시작으로 둔다(새 일정은 시작이 날짜 자리다).
    // 00:00부터 23:59(또는 00:00)까지는 옛 DB가 날짜만 아는 일정을 넣은 꼴이라 시각 없는 날짜로 옮기고, 같은 날이면 하루짜리로 둔다
    private fun scheduleMoments(legacy: LegacySchedule): Pair<Moment?, Moment?> {
        val (start, end) = moments(legacy)
        val from = start ?: end
        val to = end.takeIf { start != null }
        val dateOnly = from?.time == LocalTime.MIDNIGHT && (to == null || to.time in END_OF_DAY)
        val first = if (dateOnly) from?.copy(time = null) else from
        val last = if (dateOnly) to?.copy(time = null) else to
        return first to last?.takeUnless { it.time == null && it.date == first?.date }
    }

    // 옛 DB의 반복은 "FREQ=WEEKLY;BYDAY=…;UNTIL=yyyyMMdd" 꼴뿐이다. 그 밖의 규칙은 옮기지 않는다
    private fun repeat(rule: String): Repeat? {
        val parts = rule.split(';').associate { it.substringBefore('=') to it.substringAfter('=') }
        val weekdays = parts["BYDAY"].orEmpty().split(',').filter { it.isNotEmpty() }.map { WEEKDAYS[it] }
        val until = try {
            parts["UNTIL"]?.let { LocalDate.parse(it.take(BASIC_DATE_LENGTH), DateTimeFormatter.BASIC_ISO_DATE) }
        } catch (_: DateTimeParseException) {
            return null
        }
        if (parts["FREQ"] != "WEEKLY" || !RULE_PARTS.containsAll(parts.keys) || null in weekdays) return null
        return Repeat(
            frequency = RepeatFrequency.WEEKLY,
            interval = 1,
            weekdays = weekdays.filterNotNull().distinct().sortedBy { it.value % DAYS_IN_WEEK }, // 일요일부터
            monthDay = null,
            nth = null,
            nthWeekday = null,
            month = null,
            until = until,
            count = null,
            skipDates = emptyList(),
        )
    }

    // 도메인 규칙에 걸리면 그 칸만 빼고 적는다
    private fun <T> orNote(name: String, notes: MutableList<String>, build: () -> T): T? = try {
        build()
    } catch (e: InvalidInputException) {
        notes += "$name 옮기지 않음(${e.message})"
        null
    }

    private const val ONLINE = "온라인"
    private val WHITESPACE = Regex("\\s+")
    private const val BASIC_DATE_LENGTH = 8
    private const val DAYS_IN_WEEK = 7
    private val END_OF_DAY = listOf(LocalTime.MIDNIGHT, LocalTime.of(23, 59))
    private val SENTENCE_END = Regex("(?<=[^0-9]\\.)\\s+") // "2027. 2월"의 점은 문장 끝이 아니다
    private val PREFERRED = Regex("^우대\\s*(사항|조건)?\\s*[:：]\\s*")
    private val CONNECTIVES = listOf("며", "고")
    private const val OPENING = "([{"
    private const val CLOSING = ")]}"
    private val RULE_PARTS = setOf("FREQ", "BYDAY", "UNTIL")
    private val WEEKDAYS = mapOf(
        "SU" to DayOfWeek.SUNDAY,
        "MO" to DayOfWeek.MONDAY,
        "TU" to DayOfWeek.TUESDAY,
        "WE" to DayOfWeek.WEDNESDAY,
        "TH" to DayOfWeek.THURSDAY,
        "FR" to DayOfWeek.FRIDAY,
        "SA" to DayOfWeek.SATURDAY,
    )
}
