package io.wid.dearby.application.collection

import io.wid.dearby.application.activity.ActivityDraft
import io.wid.dearby.application.activity.CollectedScheduleValue
import io.wid.dearby.application.activity.CollectedValues
import io.wid.dearby.application.activity.ScheduleDraft
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.Joining
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.ScheduleGroup
import io.wid.dearby.domain.activity.TrackTarget
import io.wid.dearby.domain.collection.CollectedActivity
import io.wid.dearby.domain.collection.CollectedMoment
import io.wid.dearby.domain.collection.CollectedPlace
import io.wid.dearby.domain.collection.CollectedRange
import io.wid.dearby.domain.collection.CollectedSchedule
import io.wid.dearby.domain.program.ProgramId
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeParseException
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
        return values
    }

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
    private val URL = Regex(Activity.URL_PATTERN)
    private const val URL_MAX_LENGTH = 500
}
