package io.wid.dearby.adaptor.web.v1.timetables

import io.wid.dearby.adaptor.web.v1.activities.MomentResponse
import io.wid.dearby.adaptor.web.v1.activities.PlaceRequest
import io.wid.dearby.application.timetable.MyActivityTimetable
import io.wid.dearby.application.timetable.MyBlock
import io.wid.dearby.application.timetable.TimetableDraft
import io.wid.dearby.application.timetable.TimetableItemDraft
import io.wid.dearby.application.timetable.TimetableResult
import io.wid.dearby.application.timetable.TodayCard
import io.wid.dearby.application.timetable.TodayState
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.timetable.DayTime
import io.wid.dearby.domain.timetable.MyChoice
import io.wid.dearby.domain.timetable.MyEntry
import io.wid.dearby.domain.timetable.MyItem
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
import java.time.LocalDate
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
// participant는 보는 사람이 확정된 참가자인지("내 일정"이 있고 담을 수 있다), pickedCount는 그 사람이 담은 항목 수다
// (하나라도 담았으면 화면이 "내 일정"을 먼저 보인다). 확정된 참가자가 아니면 false · 0이다
data class TimetableResponse(
    val activityId: UUID,
    val view: TimetableView,
    val tags: List<String>,
    val participant: Boolean,
    val pickedCount: Int,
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
                participant = result.participant,
                pickedCount = result.picked.size,
                sections = owners.map { (scheduleId, title, whole) ->
                    TimetableSectionResponse(
                        scheduleId = scheduleId,
                        title = title,
                        from = whole.from?.let(MomentResponse::from),
                        to = whole.to?.let(MomentResponse::from),
                        items = byOwner.getValue(scheduleId).sortedBy { it.start }.map { item ->
                            TimetableItemResponse.from(
                                item,
                                activity,
                                whole.from?.date,
                                item.id in result.linkVisible,
                                item.id in result.picked,
                            )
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
// pickable은 골라 담는 항목인지(대상에 골라 담기 구분의 항목이 있다), picked는 보는 사람이 담았는지다.
// online은 접속 링크가 있는지이고 onlineUrl은 볼 수 있는 사람에게만 실린다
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
    val picked: Boolean,
    val tags: List<String>,
    val label: String?,
    val audience: String?,
    val speakers: List<Speaker>,
    val parts: List<TimetablePart>,
    val sourceUrl: String?,
    val collected: Boolean, // 자동 수집이 넣은 항목인지(docs/api/timetable.md "수집으로 들어온 항목")
) {
    companion object {
        // anchor는 전체 시간의 시작 날짜(모르면 null)
        fun from(item: TimetableItem, activity: Activity, anchor: LocalDate?, linkVisible: Boolean, picked: Boolean) =
            with(item) {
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
                    picked = picked,
                    tags = tags,
                    label = label,
                    audience = audience,
                    speakers = speakers,
                    parts = parts,
                    sourceUrl = sourceUrl,
                    collected = collected,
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

// "내 일정"의 한 줄. type이 ITEM이면 내 항목(item, picked: 담은 항목인지, overlapping: 내 다른 항목과 겹치는지)이고,
// CHOICE면 고를 것이 남은 시간대다: 같은 시간에 열리는 골라 담는 항목이 count개 있고 아직 아무것도 담지 않았다.
// CHOICE에는 그 항목들의 제목 · 대상 · 발표자를 싣지 않는다(고르는 화면인 "전체"에서만 보인다). 시각은 항목과 같은 모양이다
data class MyEntryResponse(
    val type: MyEntryType,
    val start: DayTimeResponse,
    val end: DayTimeResponse,
    val startAt: MomentResponse?,
    val endAt: MomentResponse?,
    val item: TimetableItemResponse?,
    val overlapping: Boolean?,
    val count: Int?,
) {
    companion object {
        fun from(entry: MyEntry, activity: Activity, anchor: LocalDate?) = MyEntryResponse(
            type = if (entry is MyItem) MyEntryType.ITEM else MyEntryType.CHOICE,
            start = DayTimeResponse.from(entry.start),
            end = DayTimeResponse.from(entry.end),
            startAt = anchor?.let { MomentResponse.from(entry.start.momentOn(it)) },
            endAt = anchor?.let { MomentResponse.from(entry.end.momentOn(it)) },
            // 내 항목의 접속 링크는 보인다(확정된 참가자이고 대상이다)
            item = (entry as? MyItem)?.let { TimetableItemResponse.from(it.item, activity, anchor, true, it.picked) },
            overlapping = (entry as? MyItem)?.overlapping,
            count = (entry as? MyChoice)?.count,
        )
    }
}

enum class MyEntryType { ITEM, CHOICE }

// 전체 시간 하나(일정의 한 회차나 활동 기간)와 그 안의 내 일정. scheduleId가 null이면 활동(이벤트)의 전체 시간이다.
// place는 일정의 장소(없으면 내 구분으로 해석한 활동의 장소), onlineUrl은 일정의 접속 링크다.
// overlapping은 같은 응답의 다른 칸과 시간이 겹치는지다(계약 "시간이 겹치는 칸은 겹친다고 표시"). 취소한 회차는 겹침을 세지 않는다.
// 회차 예외(docs/api/timetable.md "회차 예외")는 entries 뒤에 더했다: changed(이 회차만 고쳤는지, 활동 응답의 회차와 같은 뜻),
// changedFields(바꾼 칸 이름, 바꾼 값은 위 칸에 들어 있다),
// cancelled(취소한 회차), makeup(보강), holiday(시작한 날이 쉬는 날이면 그 쉬는 날, 아니면 null)
data class MyBlockResponse(
    val activityId: UUID,
    val activityName: String,
    val scheduleId: UUID?,
    val title: String?,
    val from: MomentResponse?,
    val to: MomentResponse?,
    val place: Place?,
    val onlineUrl: String?,
    val overlapping: Boolean,
    val entries: List<MyEntryResponse>,
    val changed: Boolean,
    val changedFields: List<String>,
    val cancelled: Boolean,
    val makeup: Boolean,
    val holiday: BlockHolidayResponse?,
) {
    companion object {
        fun from(block: MyBlock, others: List<MyBlock> = emptyList()) = with(block) {
            val span = span()
            MyBlockResponse(
                activityId = activity.activity.id,
                activityName = activity.activity.name,
                scheduleId = scheduleId,
                title = title,
                from = from?.let(MomentResponse::from),
                to = to?.let(MomentResponse::from),
                place = place,
                onlineUrl = onlineUrl,
                overlapping = !cancelled && span != null && others.any { other ->
                    other !== block && !other.cancelled &&
                        other.span()?.let { it.first < span.second && span.first < it.second } == true
                },
                entries = entries.map { MyEntryResponse.from(it, activity.activity, from?.date) },
                changed = changed.isNotEmpty(),
                changedFields = changed,
                cancelled = cancelled,
                makeup = makeup,
                holiday = holiday?.let { BlockHolidayResponse(it.from, it.to, it.name) },
            )
        }
    }
}

// 쉬는 날 하나(그날 포함, 이름은 없을 수 있다)
data class BlockHolidayResponse(val from: LocalDate, val to: LocalDate, val name: String?)

// 한 활동의 "내 일정": 전체 시간마다(활동의 전체 시간이 먼저, 이어서 내 일정의 순서). 날짜는 그 일정의 것이다(반복 일정이면 첫 회차)
data class MyActivityTimetableResponse(val activityId: UUID, val pickedCount: Int, val blocks: List<MyBlockResponse>) {
    companion object {
        fun from(mine: MyActivityTimetable) = MyActivityTimetableResponse(
            mine.activity.activity.id,
            mine.pickedCount,
            mine.blocks.map { MyBlockResponse.from(it) },
        )
    }
}

// 내 시간표: from부터 to까지 걸친 칸(시작 순서)
data class MyTimetableResponse(val from: LocalDate, val to: LocalDate, val blocks: List<MyBlockResponse>)

// 홈의 "오늘" 카드 하나: 오늘의 전체 시간과 지금(current) · 다음(next). block의 entries는 그날의 내 일정 전부다
data class TodayCardResponse(
    val block: MyBlockResponse,
    val state: TodayState,
    val current: MyEntryResponse?,
    val next: MyEntryResponse?,
) {
    companion object {
        fun from(card: TodayCard, all: List<MyBlock>) = with(card) {
            val activity = block.activity.activity
            TodayCardResponse(
                MyBlockResponse.from(block, all),
                state,
                current?.let { MyEntryResponse.from(it, activity, block.from?.date) },
                next?.let { MyEntryResponse.from(it, activity, block.from?.date) },
            )
        }
    }
}

data class TodayResponse(val date: LocalDate, val cards: List<TodayCardResponse>)

// 담은 결과: 담은 항목, 그 항목과 시간이 겹치는 내 다른 항목(겹친다고 알리되 막지 않는다),
// 같은 시간대여서 대신 뺀 항목(화면이 "○○ 대신 담았어요 · 되돌리기"를 보이고, 되돌리기는 DELETE ?restore=에 넘긴다)
data class PickResponse(
    val itemId: UUID,
    val picked: Boolean,
    val overlapItemIds: List<UUID>,
    val replacedItemIds: List<UUID>,
)
