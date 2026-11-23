package io.wid.dearby.domain.calendar

import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.Repeat
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

// 캘린더 파일(RFC 5545 iCalendar, docs/api/calendar-feed.md "ics의 모양"). 구독 주소가 내는 글 전체다.
// 규칙은 dearby-contracts product/02-states-policies.md "캘린더로 내보내기"의 표를 따른다. 여기는 글로 적는 일만 하고
// 무엇을 넣을지는 CalendarEntries가 정한다. 시각은 한국 시각(Asia/Seoul)으로 적고 VTIMEZONE을 함께 넣는다(일광 절약 시간 없음)
data class IcsCalendar(val name: String, val events: List<IcsEvent>) {

    // stamp는 만든 시각(DTSTAMP)이다. 줄은 CRLF로 끝내고 75옥텟을 넘으면 접는다(RFC 5545 3.1)
    fun write(stamp: OffsetDateTime): String {
        val dtstamp = UTC_STAMP.format(stamp.withOffsetSameInstant(ZoneOffset.UTC))
        val lines = HEADER + listOf("X-WR-CALNAME:${text(name)}", "NAME:${text(name)}") + TIMEZONE +
            events.flatMap { it.lines(dtstamp) } + "END:VCALENDAR"
        return lines.joinToString("") { fold(it) + CRLF }
    }

    companion object {
        const val CONTENT_TYPE = "text/calendar;charset=UTF-8"
        const val ZONE = "Asia/Seoul"
        val SEOUL: ZoneId = ZoneId.of(ZONE)

        private const val CRLF = "\r\n"
        private const val MAX_LINE_OCTETS = 75
        private val UTC_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")

        // 가져가는 주기의 바람(REFRESH-INTERVAL은 RFC 7986, X-PUBLISHED-TTL은 Outlook). 캘린더 앱이 따를지는 앱마다 다르다
        private val HEADER = listOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//Dearby//Calendar Feed//KO",
            "CALSCALE:GREGORIAN",
            "METHOD:PUBLISH",
            "X-WR-TIMEZONE:$ZONE",
            "REFRESH-INTERVAL;VALUE=DURATION:PT1H",
            "X-PUBLISHED-TTL:PT1H",
        )
        private val TIMEZONE = listOf(
            "BEGIN:VTIMEZONE",
            "TZID:$ZONE",
            "BEGIN:STANDARD",
            "DTSTART:19700101T000000",
            "TZOFFSETFROM:+0900",
            "TZOFFSETTO:+0900",
            "TZNAME:KST",
            "END:STANDARD",
            "END:VTIMEZONE",
        )

        // TEXT 값(RFC 5545 3.3.11): 역슬래시 · 쌍반점 · 쉼표 앞에 역슬래시를 붙이고 줄바꿈은 \n으로 적는다. 다른 제어 문자는 뺀다
        internal fun text(value: String): String = buildString {
            value.replace("\r\n", "\n").replace('\r', '\n').forEach { char ->
                when {
                    char == '\\' || char == ';' || char == ',' -> append('\\').append(char)
                    char == '\n' -> append("\\n")
                    char.isISOControl() -> Unit
                    else -> append(char)
                }
            }
        }

        // 한 줄을 75옥텟(UTF-8) 이하의 줄들로 접는다. 이어지는 줄은 공백 한 칸으로 시작하고, 글자(코드 포인트) 가운데를 자르지 않는다
        internal fun fold(line: String): String {
            if (line.toByteArray().size <= MAX_LINE_OCTETS) return line
            val folded = StringBuilder()
            var octets = 0
            var index = 0
            while (index < line.length) {
                val codePoint = line.codePointAt(index)
                val size = String(Character.toChars(codePoint)).toByteArray().size
                if (octets + size > MAX_LINE_OCTETS) {
                    folded.append(CRLF).append(' ')
                    octets = 1
                }
                folded.appendCodePoint(codePoint)
                octets += size
                index += Character.charCount(codePoint)
            }
            return folded.toString()
        }
    }
}

// 캘린더 항목 하나(VEVENT): 일정 하나나 반복 묶음 하나, 발표 예정일 하나.
// start · end는 시각이 둘 다 있거나(시각이 있는 항목) 둘 다 없다(종일 항목). end는 그 순간(종일이면 그날)까지다.
// busy는 바쁨(TRANSP:OPAQUE) · 한가함(TRANSPARENT)이다. onlineUrl은 받는 사람이 볼 수 있는 접속 링크, pageUrl은 활동 페이지 링크다.
// repeat가 있으면 반복 묶음이다(RRULE, 건너뛸 날은 EXDATE). 제목에 회차 번호를 넣지 않는다: 모든 회차의 제목이 같다.
// recurrenceId · cancelled는 반복 묶음의 한 회차만 바꾸거나 취소한 예외 항목의 자리다(같은 uid, 그 회차의 원래 시작, "이 일정만").
// exdates는 건너뛸 날 밖에 더 빼는 회차의 날짜다(쉬는 날, EXDATE)
data class IcsEvent(
    val uid: String,
    val summary: String,
    val start: Moment,
    val end: Moment?,
    val busy: Boolean,
    val place: Place? = null,
    val onlineUrl: String? = null,
    val pageUrl: String? = null,
    val repeat: Repeat? = null,
    val recurrenceId: Moment? = null,
    val cancelled: Boolean = false,
    val agenda: List<String> = emptyList(), // 설명에 적을 시간표 줄(공통 항목과 담은 항목, 순서대로)
    val exdates: List<LocalDate> = emptyList(),
) {
    init {
        require(end == null || (start.time == null) == (end.time == null)) { "시작과 끝의 시각은 함께 있거나 함께 없다" }
        require(recurrenceId == null || repeat == null) { "예외 항목에는 반복 규칙을 적지 않는다" }
    }

    internal fun lines(dtstamp: String): List<String> = buildList {
        add("BEGIN:VEVENT")
        add("UID:$uid")
        add("DTSTAMP:$dtstamp")
        recurrenceId?.let { add("RECURRENCE-ID${value(it.date, it.time)}") }
        add("DTSTART${value(start.date, start.time)}")
        // 종일 항목의 DTEND는 끝난 다음 날이다(RFC 5545 3.6.1: 끝은 포함하지 않는다)
        if (start.time == null) {
            add("DTEND${value((end ?: start).date.plusDays(1), null)}")
        } else if (end != null) {
            add("DTEND${value(end.date, end.time)}")
        }
        repeat?.let { rule ->
            add("RRULE:${rrule(rule)}")
            (rule.skipDates + exdates).distinct().sorted().forEach { add("EXDATE${value(it, start.time)}") }
        }
        add("SUMMARY:${IcsCalendar.text(summary)}")
        addAll(locationLines())
        description()?.let { add("DESCRIPTION:${IcsCalendar.text(it)}") }
        pageUrl?.let { add("URL:$it") }
        add("TRANSP:${if (busy) "OPAQUE" else "TRANSPARENT"}")
        if (cancelled) add("STATUS:CANCELLED")
        add("END:VEVENT")
    }

    // 계약의 표: LOCATION은 장소 이름과 주소(없으면 접속 링크), GEO와 애플 전용 칸은 좌표가 있을 때만,
    // CONFERENCE는 접속 링크가 있을 때만
    private fun locationLines(): List<String> = buildList {
        val placeText = place?.let { found ->
            listOfNotNull(found.name, found.address).distinct().joinToString(", ").ifEmpty { found.short }
        }
        (placeText ?: onlineUrl)?.let { add("LOCATION:${IcsCalendar.text(it)}") }
        val lat = place?.lat?.let(::coordinate)
        val lng = place?.lng?.let(::coordinate)
        if (place != null && lat != null && lng != null) {
            add("GEO:$lat;$lng")
            // 애플 캘린더는 GEO만으로 지도를 그리지 않는다. 이름 · 주소는 따옴표 안의 매개변수라 따옴표와 제어 문자를 뺀다
            val params = listOfNotNull(
                "VALUE=URI",
                place.address?.let { "X-ADDRESS=\"${parameter(it)}\"" },
                "X-APPLE-RADIUS=$APPLE_RADIUS",
                (place.name ?: placeText)?.let { "X-TITLE=\"${parameter(it)}\"" },
            )
            add("X-APPLE-STRUCTURED-LOCATION;${params.joinToString(";")}:geo:$lat,$lng")
        }
        onlineUrl?.let { add("CONFERENCE;VALUE=URI:$it") }
    }

    // 설명: 접속 링크, 시간표 줄, 활동 페이지 링크 순서로 한 줄씩. CONFERENCE를 읽지 못하는 앱에서도 누를 수 있게 접속 링크를 여기에도 적는다
    private fun description(): String? = (
        listOfNotNull(onlineUrl?.let { "온라인 접속: $it" }) + agenda + listOfNotNull(pageUrl?.let { "활동 페이지: $it" })
        ).joinToString("\n").ifEmpty { null }

    // docs/api/activity.md "피드로 내보낼 때": FREQ · INTERVAL · WKST=SU를 늘 적고 나머지는 있을 때만 붙인다. UNTIL은 시각이 있는
    // 일정이면 그날 23:59:59 서울을 UTC로 바꾼 값, 종일 일정이면 날짜다(DTSTART와 값 종류가 같아야 한다, RFC 5545 3.3.10)
    private fun rrule(rule: Repeat): String = listOfNotNull(
        "FREQ=${rule.frequency.name}",
        "INTERVAL=${rule.interval}",
        "WKST=SU",
        rule.weekdays.takeIf { it.isNotEmpty() }?.let { days -> "BYDAY=${days.joinToString(",") { it.name.take(2) }}" },
        rule.nthWeekday?.let { "BYDAY=${rule.nth}${it.name.take(2)}" },
        rule.monthDay?.let { "BYMONTHDAY=$it" },
        rule.month?.let { "BYMONTH=$it" },
        rule.until?.let { until ->
            if (start.time == null) {
                "UNTIL=${DATE.format(until)}"
            } else {
                val end = until.atTime(LocalTime.MAX).atZone(IcsCalendar.SEOUL).withZoneSameInstant(ZoneOffset.UTC)
                "UNTIL=${UTC_DATE_TIME.format(end)}"
            }
        },
        rule.count?.let { "COUNT=$it" },
    ).joinToString(";")

    private companion object {
        const val APPLE_RADIUS = 72 // 애플 캘린더가 장소 주변으로 잡는 반경(m)의 기본값
        val DATE: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
        val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
        val UTC_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")

        // 날짜(;VALUE=DATE)나 한국 시각의 날짜와 시각(;TZID=Asia/Seoul) 값. 앞의 매개변수와 쌍점까지 적는다
        fun value(date: LocalDate, time: LocalTime?): String = if (time == null) {
            ";VALUE=DATE:${DATE.format(date)}"
        } else {
            ";TZID=${IcsCalendar.ZONE}:${DATE_TIME.format(date.atTime(time))}"
        }

        // 좌표는 늘 소수점 꼴로(Double의 글자는 아주 작은 값에서 1.0E-4처럼 지수로 나온다)
        fun coordinate(value: Double): String = java.math.BigDecimal.valueOf(value).toPlainString()

        // 따옴표로 감싼 매개변수 값: 따옴표는 쓸 수 없어 작은따옴표로 바꾸고 제어 문자는 뺀다(RFC 5545 3.2)
        fun parameter(value: String): String = value.replace('"', '\'').filterNot { it.isISOControl() }
    }
}
