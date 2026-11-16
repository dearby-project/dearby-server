package io.wid.dearby.adaptor.web.v1.timetables

import io.wid.dearby.adaptor.web.v1.activities.MomentResponse
import io.wid.dearby.adaptor.web.v1.activities.PlaceRequest
import io.wid.dearby.application.timetable.TimetableDraft
import io.wid.dearby.application.timetable.TimetableItemDraft
import io.wid.dearby.application.timetable.TimetableResult
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.timetable.DayTime
import io.wid.dearby.domain.timetable.Speaker
import io.wid.dearby.domain.timetable.Timetable
import io.wid.dearby.domain.timetable.TimetableItem
import io.wid.dearby.domain.timetable.TimetableItemKind
import io.wid.dearby.domain.timetable.TimetablePart
import io.wid.dearby.domain.timetable.TimetableView
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID

// 시간표 바꾸기 본문(PUT /v1/activities/{id}/timetable). 전체 바꾸기라 빠진 항목은 지워진다. 길이 · 주소 · 시각(HH:mm)은 인가보다 먼저
// 보고(@Valid) 정리와 나머지 규칙(끝이 시작보다 뒤, 겹침, 전체 시간 안)은 Timetable · TimetableItem이 맡는다
data class TimetableRequest(
    val view: TimetableView = TimetableView.LIST,
    @field:Valid @field:Size(max = Timetable.MAX_ITEM_COUNT) val items: List<TimetableItemRequest> = emptyList(),
) {
    fun toDraft() = TimetableDraft(view, items.map { it.toDraft() })
}

// 며칠째(day, 0부터: 그 일정이나 활동의 시작 날짜가 0)의 몇 시(time, HH:mm)
data class DayTimeRequest(
    @field:Min(0) @field:Max(DayTime.MAX_DAY.toLong()) val day: Int = 0,
    @field:Pattern(regexp = Moment.TIME_PATTERN) val time: String,
) {
    fun toDayTime() = DayTime(day, LocalTime.parse(time))
}

// 항목 하나. id는 고칠 때 그 항목을 가리키고 새 항목에는 넣지 않는다. scheduleId를 빼면 활동의 전체 시간에 딸린 항목이다.
// 쉬는 시간(BREAK)은 제목과 시각만 남는다(다른 칸은 버린다)
data class TimetableItemRequest(
    val id: UUID? = null,
    val scheduleId: UUID? = null,
    val kind: TimetableItemKind = TimetableItemKind.ITEM,
    @field:NotBlank @field:Size(max = TimetableItem.TITLE_MAX_LENGTH) val title: String,
    @field:Size(max = TimetableItem.DESCRIPTION_MAX_LENGTH) val description: String? = null,
    @field:Valid val start: DayTimeRequest,
    @field:Valid val end: DayTimeRequest,
    @field:Valid val place: PlaceRequest? = null,
    @field:Size(max = Activity.URL_MAX_LENGTH)
    @field:Pattern(regexp = Activity.URL_PATTERN)
    val onlineUrl: String? = null,
    @field:Size(max = TimetableItemRequest.MAX_TRACK_COUNT) val trackIds: List<UUID> = emptyList(),
    @field:Size(max = TimetableItem.MAX_TAG_COUNT) val tags: List<String> = emptyList(),
    @field:Size(max = TimetableItem.LABEL_MAX_LENGTH) val label: String? = null,
    @field:Size(max = TimetableItem.AUDIENCE_MAX_LENGTH) val audience: String? = null,
    @field:Valid @field:Size(max = TimetableItem.MAX_SPEAKER_COUNT) val speakers: List<SpeakerRequest> = emptyList(),
    @field:Valid @field:Size(max = TimetableItem.MAX_PART_COUNT) val parts: List<PartRequest> = emptyList(),
    @field:Size(max = Activity.URL_MAX_LENGTH)
    @field:Pattern(regexp = Activity.URL_PATTERN)
    val sourceUrl: String? = null,
) {
    fun toDraft() = TimetableItemDraft(
        id = id,
        scheduleId = scheduleId,
        kind = kind,
        title = title,
        description = description,
        start = start.toDayTime(),
        end = end.toDayTime(),
        // 항목의 장소는 이름 · 주소 · 좌표만 둔다(짧은 꼴은 없다)
        place = place?.toPlace()?.let { Place.create(it.name, it.address, null, it.lat, it.lng) },
        onlineUrl = onlineUrl,
        trackIds = trackIds,
        tags = tags,
        label = label,
        audience = audience,
        speakers = speakers.map { it.toSpeaker() },
        parts = parts.map { TimetablePart.create(it.title, it.description, it.speakers.map { s -> s.toSpeaker() }) },
        sourceUrl = sourceUrl,
    )

    companion object {
        const val MAX_TRACK_COUNT = 100 // 묶음 5개 × 항목 20개
    }
}

// 발표자: 이름만 필수다. 글자로만 적는다(회원과 잇지 않는다)
data class SpeakerRequest(
    @field:NotBlank @field:Size(max = Speaker.NAME_MAX_LENGTH) val name: String,
    @field:Size(max = Speaker.TEXT_MAX_LENGTH) val affiliation: String? = null,
    @field:Size(max = Speaker.TEXT_MAX_LENGTH) val bio: String? = null,
    @field:Size(max = Activity.URL_MAX_LENGTH)
    @field:Pattern(regexp = Activity.URL_PATTERN)
    val imageUrl: String? = null,
) {
    fun toSpeaker() = Speaker.create(name, affiliation, bio, imageUrl)
}

// 파트: 한 시간대에 여럿이 이어서 발표할 때의 한 꼭지
data class PartRequest(
    @field:NotBlank @field:Size(max = TimetableItem.TITLE_MAX_LENGTH) val title: String,
    @field:Size(max = TimetableItem.DESCRIPTION_MAX_LENGTH) val description: String? = null,
    @field:Valid @field:Size(max = TimetableItem.MAX_SPEAKER_COUNT) val speakers: List<SpeakerRequest> = emptyList(),
)

// 활동의 시간표("전체" 보기). view는 호스트가 고른 기본 보기, tags는 항목에 쓰인 태그(처음 나온 순서), sections는 전체 시간마다의
// 항목이다: 활동의 전체 시간에 바로 딸린 항목(scheduleId null, 이벤트)이 먼저, 이어서 일정마다(활동의 일정 순서). 항목이 없는 일정은 없다
data class TimetableResponse(
    val activityId: UUID,
    val view: TimetableView,
    val tags: List<String>,
    val sections: List<TimetableSectionResponse>,
) {
    companion object {
        fun from(result: TimetableResult): TimetableResponse {
            val activity = result.activity.activity
            val byOwner = result.timetable.items.groupBy { it.scheduleId }
            val schedules = activity.allSchedules().filter { it.id in byOwner }
            val owners = listOfNotNull(byOwner[null]?.let { Triple(null, null, activity.period) }) +
                schedules.map { Triple(it.id, it.title, MomentRange(it.from, it.to)) }
            return TimetableResponse(
                activityId = activity.id,
                view = result.timetable.view,
                tags = result.timetable.items.flatMap { it.tags }.distinct(),
                sections = owners.map { (scheduleId, title, whole) ->
                    TimetableSectionResponse(
                        scheduleId = scheduleId,
                        title = title,
                        from = whole.from?.let(MomentResponse::from),
                        to = whole.to?.let(MomentResponse::from),
                        items = byOwner.getValue(scheduleId).sortedBy { it.start }.map { item ->
                            TimetableItemResponse.from(item, activity, whole, item.id in result.linkVisible)
                        },
                    )
                },
            )
        }
    }
}

// 전체 시간 하나와 그 안의 항목(시작 순서). scheduleId가 null이면 활동(이벤트)의 전체 시간(활동 기간)이고 title도 null이다.
// from · to는 그 전체 시간이다(반복 일정이면 첫 회차). 반복 규칙과 회차는 활동 · 타임라인 응답의 같은 일정에서 읽는다
data class TimetableSectionResponse(
    val scheduleId: UUID?,
    val title: String?,
    val from: MomentResponse?,
    val to: MomentResponse?,
    val items: List<TimetableItemResponse>,
)

// 항목 하나. start · end는 전체 시간의 시작 날짜에서 며칠째의 몇 시이고, startAt · endAt은 그것을 날짜로 옮긴 값이다(전체 시간의 시작
// 날짜를 모르면 null, 반복 일정이면 첫 회차의 날짜: 다른 회차는 그 회차의 시작 날짜에 day를 더한다).
// pickable은 골라 담는 항목인지(대상에 골라 담기 구분의 항목이 있다)다. online은 접속 링크가 있는지이고 onlineUrl은 볼 수 있는 사람에게만 실린다
data class TimetableItemResponse(
    val id: UUID,
    val kind: TimetableItemKind,
    val title: String,
    val description: String?,
    val start: DayTimeResponse,
    val end: DayTimeResponse,
    val startAt: MomentResponse?,
    val endAt: MomentResponse?,
    val place: Place?,
    val online: Boolean,
    val onlineUrl: String?,
    val trackIds: List<UUID>,
    val pickable: Boolean,
    val tags: List<String>,
    val label: String?,
    val audience: String?,
    val speakers: List<Speaker>,
    val parts: List<TimetablePart>,
    val sourceUrl: String?,
) {
    companion object {
        fun from(item: TimetableItem, activity: Activity, whole: MomentRange, linkVisible: Boolean) = with(item) {
            val anchor = whole.from?.date
            TimetableItemResponse(
                id = id,
                kind = kind,
                title = title,
                description = description,
                start = DayTimeResponse.from(start),
                end = DayTimeResponse.from(end),
                startAt = anchor?.let { MomentResponse.from(start.momentOn(it)) },
                endAt = anchor?.let { MomentResponse.from(end.momentOn(it)) },
                place = place,
                online = onlineUrl != null,
                onlineUrl = onlineUrl.takeIf { linkVisible },
                trackIds = trackIds,
                pickable = pickable(activity),
                tags = tags,
                label = label,
                audience = audience,
                speakers = speakers,
                parts = parts,
                sourceUrl = sourceUrl,
            )
        }
    }
}

data class DayTimeResponse(val day: Int, val time: String) {
    companion object {
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")

        fun from(dayTime: DayTime) = DayTimeResponse(dayTime.day, dayTime.time.format(TIME))
    }
}
