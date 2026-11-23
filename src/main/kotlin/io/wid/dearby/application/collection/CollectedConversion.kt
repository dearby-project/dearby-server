package io.wid.dearby.application.collection

import io.wid.dearby.application.activity.ActivityDraft
import io.wid.dearby.application.activity.CollectedScheduleValue
import io.wid.dearby.application.activity.CollectedValues
import io.wid.dearby.application.activity.ScheduleDraft
import io.wid.dearby.application.timetable.CollectedTimetableValue
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.Joining
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.ScheduleGroup
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.Track
import io.wid.dearby.domain.activity.TrackGroup
import io.wid.dearby.domain.activity.TrackTarget
import io.wid.dearby.domain.collection.CollectedActivity
import io.wid.dearby.domain.collection.CollectedMoment
import io.wid.dearby.domain.collection.CollectedPlace
import io.wid.dearby.domain.collection.CollectedRange
import io.wid.dearby.domain.collection.CollectedSchedule
import io.wid.dearby.domain.collection.CollectedTimetableItem
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.timetable.DayTime
import io.wid.dearby.domain.timetable.Speaker
import io.wid.dearby.domain.timetable.TimetableItem
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.UUID

// 수집한 값과 활동 사이의 바꾸기(docs/api/collection.md "수집한 활동"). DB를 보지 않는다
internal object CollectedConversion {

    /**
     * 활동 규칙으로 확인한 값. 활동 본문과 같은 규칙(길이 · 주소 · 날짜 순서 · 일정 모양)으로 보고, 틀리면 칸 이름을 단 400이다.
     * @throws InvalidInputException 규칙에 맞지 않을 때
     */
    @Throws(InvalidInputException::class)
    fun values(collected: CollectedActivity, programId: ProgramId): CollectedValues {
        val values = CollectedValues(
            name = collected.name,
            recruitment = range(collected.recruitment, "recruitment"),
            period = range(collected.period, "period"),
            place = collected.place?.let { Place.create(it.name, it.address, it.short, null, null) },
            applyUrl = collected.applyUrl?.trim()?.ifEmpty { null },
            officialUrl = collected.officialUrl?.trim()?.ifEmpty { null },
            description = collected.description,
            descriptionSourceUrl = collected.descriptionSourceUrl?.trim()?.ifEmpty { null },
            eligibility = collected.eligibility,
            preferredEligibility = collected.preferredEligibility,
            fee = collected.fee,
            benefits = collected.benefits,
            schedules = collected.schedules.mapIndexed { index, schedule ->
                CollectedScheduleValue(
                    phase = schedule.phase,
                    title = schedule.title,
                    from = schedule.from?.let { moment(it, "schedules[$index].from") },
                    to = schedule.to?.let { moment(it, "schedules[$index].to") },
                    dateLabel = schedule.dateLabel?.trim()?.ifEmpty { null },
                    // 원문 링크는 https 500자까지만 쓰고 틀리면 버린다(그 일정은 활동의 출처 링크로 보낸다)
                    sourceUrl = schedule.sourceUrl?.trim()?.takeIf(::storableUrl),
                )
            },
        )
        validate(values, programId)
        timetable(collected, values)
        return values
    }

    /**
     * 수집한 시간표를 확인한 값(docs/api/collection.md "수집한 시간표"). 항목마다 칸 규칙(시간표 항목과 같은 길이 · 개수), 시각(날짜 + 시각, 끝이 시작보다 뒤),
     * 딸린 블록(schedule은 수집한 일정의 제목, 비면 활동 기간), 블록 안에 드는지, 같은 블록 · 같은 트랙끼리 겹치지 않는지, 개수 상한을 본다.
     * 거절 이유는 Claude가 고칠 수 있게 칸 자리와 까닭을 단다. 원문 링크는 https 500자가 아니면 그 링크만 버린다.
     * @throws InvalidInputException 규칙에 맞지 않을 때
     */
    @Throws(InvalidInputException::class)
    fun timetable(collected: CollectedActivity, values: CollectedValues): List<CollectedTimetableValue> {
        if (collected.timetable.size > MAX_TIMETABLE_COUNT) {
            throw InvalidInputException(
                "요청 값이 올바르지 않습니다: timetable (항목은 ${MAX_TIMETABLE_COUNT}개까지, ${collected.timetable.size}개를 받음)",
            )
        }
        val items = collected.timetable.mapIndexed { index, item -> timetableValue(item, "timetable[$index]") }
        val tracks = items.mapNotNull { it.track }.distinctBy { CollectedActivity.key(it) }
        if (tracks.size > TrackGroup.MAX_TRACK_COUNT) {
            throw InvalidInputException(
                "요청 값이 올바르지 않습니다: timetable.track (트랙은 ${TrackGroup.MAX_TRACK_COUNT}개까지, ${tracks.size}개를 받음)",
            )
        }
        items.forEachIndexed { index, item -> requireInsideBlock(item, values, "timetable[$index]") }
        items.indices.groupBy { CollectedActivity.key(items[it].schedule) to CollectedActivity.key(items[it].track) }
            .values.forEach { same ->
                val sorted = same.sortedBy { items[it].start }
                sorted.zipWithNext().firstOrNull { (a, b) -> items[b].start < items[a].end }?.let { (a, b) ->
                    throw InvalidInputException(
                        "요청 값이 올바르지 않습니다: timetable[$b].start (같은 블록 · 같은 트랙(${items[b].track ?: "없음"})의 " +
                            "timetable[$a] \"${items[a].title}\"와 시간이 겹침. 동시에 열리는 세션은 track을 나눠 적고, " +
                            "모든 트랙에 걸친 항목(키노트 · 점심)은 track을 비운다)",
                    )
                }
            }
        return items
    }

    // 항목 하나의 칸 규칙. 시간표 항목 도메인 생성자가 길이 · 개수를 보고, 틀리면 칸 자리를 단 400이다
    private fun timetableValue(item: CollectedTimetableItem, field: String): CollectedTimetableValue {
        val start = dateTime(item.start ?: throw missing("$field.start"), "$field.start")
        val end = dateTime(item.end ?: throw missing("$field.end"), "$field.end")
        if (!start.isBefore(end)) throw invalid("$field.end")
        val track = item.track?.let(::cleanedText)
        if (track != null && track.length > Track.NAME_MAX_LENGTH) throw invalid("$field.track")
        val speakers = item.speakers.mapIndexed { index, speaker ->
            domainChecked("$field.speakers[$index]") {
                Speaker.create(speaker.name, speaker.affiliation, null, null)
            }
        }
        val place = item.place?.let(::cleanedText)?.let {
            domainChecked("$field.place") { Place.create(it, null, null, null, null) }
        }
        val value = CollectedTimetableValue(
            schedule = item.schedule?.let(::cleanedText),
            kind = item.kind,
            title = item.title,
            start = start,
            end = end,
            place = place,
            track = track,
            speakers = speakers,
            description = item.description?.trim()?.ifEmpty { null },
            sourceUrl = item.sourceUrl?.trim()?.takeIf(::storableUrl),
        )
        // 길이 · 개수 규칙은 시간표 항목과 같다(시각은 아래에서 블록으로 본다)
        domainChecked(field) {
            TimetableItem.create(
                UUID.randomUUID(), null, value.kind, value.title, value.description, DayTime(0, LocalTime.MIN),
                DayTime(0, LocalTime.of(0, 1)), value.place, null, emptyList(), emptyList(), null, null,
                value.speakers, emptyList(), value.sourceUrl,
            )
        }
        return value
    }

    // 항목이 딸린 블록(수집한 일정, 없으면 활동 기간)의 시간 안에 드는지. 시각을 모르는 블록은 그날 00:00부터 끝 날짜의 다음 날 00:00까지다
    private fun requireInsideBlock(item: CollectedTimetableValue, values: CollectedValues, field: String) {
        val (from, to) = blockRange(item, values, field)
        val opens = from.date.atTime(from.time ?: LocalTime.MIN)
        val closes = (to ?: from).let { end ->
            end.time?.let { end.date.atTime(it) }
                ?: end.date.plusDays(1).atStartOfDay()
        }
        val days = ChronoUnit.DAYS.between(from.date, item.end.toLocalDate())
        if (item.start < opens || item.end > closes || days > DayTime.MAX_DAY) {
            throw InvalidInputException(
                "요청 값이 올바르지 않습니다: $field.start, $field.end (${item.start} ~ ${item.end}가 " +
                    "${item.schedule?.let { "블록 \"$it\"" } ?: "활동 기간"}($opens ~ $closes) 밖)",
            )
        }
    }

    // 항목이 딸린 블록의 시작 · 끝(블록이 없으면 활동 기간). 블록 제목이 수집한 일정에 없거나 시작 날짜를 모르면 400
    private fun blockRange(
        item: CollectedTimetableValue,
        values: CollectedValues,
        field: String,
    ): Pair<Moment, Moment?> {
        if (item.schedule == null) {
            val from = values.period.from ?: throw InvalidInputException(
                "요청 값이 올바르지 않습니다: $field.schedule (활동 기간의 시작을 모르므로 블록 제목(schedule)을 적어야 함)",
            )
            return from to values.period.to
        }
        val key = CollectedActivity.key(item.schedule)
        val matching = values.schedules.filter { CollectedActivity.key(it.title) == key }
        val block = matching.firstOrNull { it.phase == SchedulePhase.ACTIVITY } ?: matching.firstOrNull()
            ?: throw InvalidInputException(
                "요청 값이 올바르지 않습니다: $field.schedule (\"${item.schedule}\"는 schedules에 없는 제목. " +
                    "블록을 schedules에 넣고 그 제목을 그대로 쓰거나, 활동 기간 전체에 딸린 항목이면 비운다)",
            )
        val from = block.from ?: throw InvalidInputException(
            "요청 값이 올바르지 않습니다: $field.schedule (블록 \"${block.title}\"에 날짜(from)가 없음)",
        )
        return from to block.to
    }

    private fun missing(field: String) =
        InvalidInputException("요청 값이 올바르지 않습니다: $field (시간표 항목은 시작 · 끝(날짜 + 시각)이 꼭 있어야 함)")

    private fun dateTime(moment: CollectedMoment, field: String): LocalDateTime {
        val parsed = moment(moment, field)
        val time = parsed.time ?: throw InvalidInputException(
            "요청 값이 올바르지 않습니다: $field.time (시간표 항목은 시각까지 있어야 함. 원문에 시각이 없으면 timetable을 비운다)",
        )
        return parsed.date.atTime(time)
    }

    // 도메인 생성자의 400(칸 이름이 items.*)을 수집 칸 자리로 바꿔 단다
    private fun <T> domainChecked(field: String, block: () -> T): T = try {
        block()
    } catch (e: InvalidInputException) {
        val inner = e.detail.substringAfter(": ", "").removePrefix("items.").substringBefore(",")
        throw invalid(if (inner.isEmpty()) field else "$field.$inner")
    }

    private fun cleanedText(value: String): String? = CollectedActivity.text(value)

    // 새 활동의 본문: 바깥 신청(EXTERNAL), 구분 · 선발 단계 없음, 일정은 모두 기본 일정
    fun draft(values: CollectedValues, programId: ProgramId) = ActivityDraft(
        programId = programId,
        name = values.name,
        recruitment = values.recruitment,
        period = values.period,
        place = values.place,
        applyUrl = values.applyUrl,
        officialUrl = values.officialUrl,
        eligibility = values.eligibility,
        preferredEligibility = values.preferredEligibility,
        fee = values.fee,
        benefits = values.benefits,
        schedules = values.schedules.map {
            ScheduleDraft(null, it.phase, it.title, it.from, it.to, it.dateLabel, emptyList(), null, null, null)
        },
        trackGroups = emptyList(),
        scheduleGroups = emptyList(),
        stages = emptyList(),
        joining = Joining.EXTERNAL,
        description = values.description,
        descriptionSourceUrl = values.descriptionSourceUrl,
        // 수집한 활동에는 원문에 공개된 접속 링크만 적는다(계약 "장소와 온라인")
        onlineLinksPublic = true,
    )

    // 활동을 수집한 값의 모양으로(기본 일정만). 할 일 없음(UNCHANGED) 판정과 배치가 받는 "이미 있는 기수"에 쓴다
    fun of(activity: Activity) = CollectedActivity(
        name = activity.name,
        recruitment = range(activity.recruitment),
        period = range(activity.period),
        place = activity.place?.let { CollectedPlace(it.name, it.address, it.short) },
        applyUrl = activity.applyUrl,
        officialUrl = activity.officialUrl,
        description = activity.description,
        descriptionSourceUrl = activity.descriptionSourceUrl,
        eligibility = activity.eligibility,
        preferredEligibility = activity.preferredEligibility,
        fee = activity.fee,
        benefits = activity.benefits,
        schedules = activity.schedules.map {
            CollectedSchedule(it.phase, it.title, it.from?.let(::moment), it.to?.let(::moment), it.dateLabel)
        },
    )

    // 도메인 생성자가 칸마다 규칙을 본다. 일정은 한 그룹에 넣어 본다(id는 버린다)
    private fun validate(values: CollectedValues, programId: ProgramId) {
        val schedules = values.schedules.map {
            Schedule.create(
                UUID.randomUUID(),
                it.phase,
                it.title,
                it.from,
                it.to,
                it.dateLabel,
                emptyList(),
                null,
                null,
                null,
            )
        }
        if (schedules.size > Activity.MAX_SCHEDULE_COUNT) throw invalid("schedules")
        Activity.create(
            id = UUID.randomUUID(),
            programId = programId,
            name = values.name,
            recruitment = values.recruitment,
            period = values.period,
            place = values.place,
            applyUrl = values.applyUrl,
            officialUrl = values.officialUrl,
            eligibility = values.eligibility,
            preferredEligibility = values.preferredEligibility,
            fee = values.fee,
            benefits = values.benefits,
            scheduleGroups = listOf(ScheduleGroup(UUID.randomUUID(), TrackTarget.EVERYONE, schedules)),
            trackGroups = emptyList(),
            description = values.description,
            descriptionSourceUrl = values.descriptionSourceUrl,
        )
    }

    private fun range(range: CollectedRange, field: String) =
        MomentRange(range.from?.let { moment(it, "$field.from") }, range.to?.let { moment(it, "$field.to") })

    private fun range(range: MomentRange) = CollectedRange(range.from?.let(::moment), range.to?.let(::moment))

    private fun moment(moment: Moment) = CollectedMoment(moment.date.toString(), moment.time?.toString())

    private fun moment(moment: CollectedMoment, field: String): Moment {
        val date = try {
            LocalDate.parse(moment.date.trim())
        } catch (_: DateTimeParseException) {
            throw invalid("$field.date")
        }
        val time = moment.time?.trim()?.ifEmpty { null }?.let {
            if (!TIME.matches(it)) throw invalid("$field.time")
            LocalTime.parse(it)
        }
        return Moment(date, time)
    }

    /**
     * 활동 · 일정의 수집 링크 칸(V91의 varchar(500)과 check `^https://\S+$`)에 그대로 넣을 수 있는 주소인지.
     * 활동 주소 규칙(https, 공백 · 제어 문자 없음)에 더해 500자까지, 유니코드 공백(U+00A0 등, DB의 \s가 볼 수 있는 것)도 없어야 한다
     */
    fun storableUrl(url: String): Boolean = url.length <= URL_MAX_LENGTH && URL.matches(url) &&
        url.none { Character.isWhitespace(it) || Character.isSpaceChar(it) }

    private fun invalid(field: String) = InvalidInputException("요청 값이 올바르지 않습니다: $field")

    private val TIME = Regex(Moment.TIME_PATTERN)
    const val MAX_TIMETABLE_COUNT = 300 // 수집 결과 하나의 시간표 항목 수(활동의 시간표는 Timetable.MAX_ITEM_COUNT까지)
    private val URL = Regex(Activity.URL_PATTERN)
    private const val URL_MAX_LENGTH = 500
}
