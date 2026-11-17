package io.wid.dearby.adaptor.web.v1.activities

import com.fasterxml.jackson.annotation.JsonFormat
import com.fasterxml.jackson.annotation.OptBoolean
import io.wid.dearby.application.activity.ActivityDraft
import io.wid.dearby.application.activity.ScheduleDraft
import io.wid.dearby.application.activity.ScheduleGroupDraft
import io.wid.dearby.application.activity.StageDraft
import io.wid.dearby.application.activity.StageRefDraft
import io.wid.dearby.application.activity.StatusOptionDraft
import io.wid.dearby.application.activity.TrackDraft
import io.wid.dearby.application.activity.TrackGroupDraft
import io.wid.dearby.application.activity.TrackOverridesDraft
import io.wid.dearby.application.activity.TrackScheduleDraft
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.JoinMode
import io.wid.dearby.domain.activity.Joining
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.Repeat
import io.wid.dearby.domain.activity.RepeatFrequency
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.StageDefinition
import io.wid.dearby.domain.activity.StageRole
import io.wid.dearby.domain.activity.StatusKind
import io.wid.dearby.domain.activity.StatusOption
import io.wid.dearby.domain.activity.Track
import io.wid.dearby.domain.activity.TrackGroup
import io.wid.dearby.domain.activity.TrackGroupIcon
import io.wid.dearby.domain.activity.TrackGroupLabel
import io.wid.dearby.domain.activity.TrackGroupSetting
import io.wid.dearby.domain.activity.TrackMode
import io.wid.dearby.domain.activity.TrackOverrides
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

// 만들기·고치기 본문(POST /v1/activities, PUT /v1/activities/{id}). 고치기도 전체 바꾸기라 빠진 칸은 지워지고 빠진 일정은 지워진다.
// programId·name은 꼭 넣는다(빠졌으면 읽을 수 없는 본문 400). 날짜(yyyy-MM-dd)·열거 값·UUID의 모양이 틀려도
// 읽을 수 없는 본문 400이다. 길이·주소·시각(HH:mm)·좌표 범위는 Activity 규칙의 값으로 인가보다 먼저 본다(@Valid).
// 정리와 나머지 규칙(자격(필수·우대)·혜택 한 줄의 길이, 끝이 시작보다 앞섬, 날짜와 글자 날짜 가운데 하나, 상태 선택지 규칙 등)은
// Activity·Schedule이 맡는다
data class ActivityRequest(
    val programId: UUID,
    @field:NotBlank @field:Size(max = Activity.NAME_MAX_LENGTH) val name: String,
    @field:Valid val recruitment: MomentRangeRequest? = null,
    @field:Valid val period: MomentRangeRequest? = null,
    @field:Valid val place: PlaceRequest? = null,
    @field:Size(max = Activity.URL_MAX_LENGTH)
    @field:Pattern(regexp = Activity.URL_PATTERN)
    val applyUrl: String? = null,
    @field:Size(max = Activity.URL_MAX_LENGTH)
    @field:Pattern(regexp = Activity.URL_PATTERN)
    val officialUrl: String? = null,
    // 소개 글(여러 줄, 2000자까지)과 그 원문 주소. 고치기는 전체 바꾸기라 빼면 지워진다(받은 값을 그대로 돌려보낸다)
    @field:Size(max = Activity.DESCRIPTION_MAX_LENGTH) val description: String? = null,
    @field:Size(max = Activity.URL_MAX_LENGTH)
    @field:Pattern(regexp = Activity.URL_PATTERN)
    val descriptionSourceUrl: String? = null,
    @field:Size(max = Activity.MAX_ELIGIBILITY_COUNT)
    val eligibility: List<String> = emptyList(),
    @field:Size(max = Activity.MAX_ELIGIBILITY_COUNT)
    val preferredEligibility: List<String> = emptyList(),
    @field:Size(max = Activity.FEE_MAX_LENGTH) val fee: String? = null,
    @field:Size(max = Activity.MAX_BENEFIT_COUNT)
    val benefits: List<String> = emptyList(),
    @field:Valid @field:Size(max = Activity.MAX_SCHEDULE_COUNT) val schedules: List<ScheduleRequest> = emptyList(),
    @field:Valid
    @field:Size(max = Activity.MAX_TRACK_GROUP_COUNT)
    val trackGroups: List<TrackGroupRequest> = emptyList(),
    // 항목을 둘 이상 붙인 일정그룹(docs/api/activity.md "일정그룹"). 기본 일정은 schedules, 항목 하나의 일정은 그 항목의
    // overrides.schedules로 보낸다
    @field:Valid
    @field:Size(max = Activity.MAX_SCHEDULE_GROUP_COUNT)
    val scheduleGroups: List<ScheduleGroupRequest> = emptyList(),
    // 선발 단계의 순서와 이름. 넣으면 선발 일정마다 stage로 단계를 가리킨다
    @field:Valid
    @field:Size(max = Activity.MAX_STAGE_COUNT)
    val selectionStages: List<SelectionStageRequest> = emptyList(),
    // 참여 방식(#117). 빼면 EXTERNAL(바깥 신청 링크). 정원 · 최소 인원은 앱 참여(INSTANT · APPROVAL)에만, 정원은 1~10000, 최소 인원은 정원 이하
    val joinMode: JoinMode = JoinMode.EXTERNAL,
    val capacity: Int? = null,
    val minParticipants: Int? = null,
) {
    fun toDraft() = ActivityDraft(
        programId = programId,
        name = name,
        recruitment = recruitment?.toRange() ?: MomentRange.UNKNOWN,
        period = period?.toRange() ?: MomentRange.UNKNOWN,
        place = place?.toPlace(),
        applyUrl = applyUrl,
        officialUrl = officialUrl,
        description = description,
        descriptionSourceUrl = descriptionSourceUrl,
        eligibility = eligibility,
        preferredEligibility = preferredEligibility,
        fee = fee,
        benefits = benefits,
        schedules = schedules.map { it.toDraft() },
        trackGroups = trackGroups.map { it.toDraft() },
        scheduleGroups = scheduleGroups.map { it.toDraft() },
        stages = selectionStages.map { StageDraft(it.id, it.name) },
        joining = Joining(joinMode, capacity, minParticipants),
    )
}

// 날짜와 시각. date(yyyy-MM-dd)는 꼭 넣고 time(HH:mm)은 모르면 빼거나 null로 둔다. 한국 시각이다.
// date는 느슨하게 읽지 않는다: 기본값으로는 정수(epoch day)와 시각이 붙은 글자도 날짜로 읽힌다.
// time을 글자로 받아 모양을 직접 본다: 시각 타입으로 받으면 24:00이 00:00으로 읽힌다(확인함)
data class MomentRequest(
    @field:JsonFormat(lenient = OptBoolean.FALSE) val date: LocalDate,
    @field:Pattern(regexp = Moment.TIME_PATTERN) val time: String? = null,
) {
    fun toMoment() = Moment(date, time?.let(LocalTime::parse))
}

// 모집 기간·활동 기간. 한쪽만 알면 한쪽만 넣는다
data class MomentRangeRequest(
    @field:Valid val from: MomentRequest? = null,
    @field:Valid val to: MomentRequest? = null,
) {
    fun toRange() = MomentRange(from?.toMoment(), to?.toMoment())
}

// 장소. 칸은 모두 선택이고 좌표는 둘을 함께 넣는다. 모두 비면 장소가 없는 것이다
data class PlaceRequest(
    @field:Size(max = Place.NAME_MAX_LENGTH) val name: String? = null,
    @field:Size(max = Place.ADDRESS_MAX_LENGTH) val address: String? = null,
    @field:Size(max = Place.SHORT_MAX_LENGTH) val short: String? = null,
    @field:Min(-Place.MAX_LAT.toLong()) @field:Max(Place.MAX_LAT.toLong()) val lat: Double? = null,
    @field:Min(-Place.MAX_LNG.toLong()) @field:Max(Place.MAX_LNG.toLong()) val lng: Double? = null,
) {
    fun toPlace() = Place.create(name, address, short, lat, lng)
}

// 항목을 둘 이상 붙인 일정그룹 하나. id는 고칠 때 그 그룹을 가리키고 새 그룹에는 넣지 않는다. trackIds는 붙일 항목(이미 저장된
// 항목의 id, 둘 이상)이다. 서로 다른 구분의 항목은 "그리고", 같은 구분의 항목은 "또는"으로 읽는다
data class ScheduleGroupRequest(
    val id: UUID? = null,
    @field:Size(max = ScheduleGroupRequest.MAX_TRACK_COUNT) val trackIds: List<UUID> = emptyList(),
    @field:Valid @field:Size(max = Activity.MAX_SCHEDULE_COUNT) val schedules: List<ScheduleRequest> = emptyList(),
) {
    fun toDraft() = ScheduleGroupDraft(id, trackIds, schedules.map { it.toDraft() })

    companion object {
        const val MAX_TRACK_COUNT = 100 // 묶음 5개 × 항목 20개
    }
}

// 선발 단계 하나. id는 고칠 때 그 단계를 가리키고 새 단계에는 넣지 않는다
data class SelectionStageRequest(
    val id: UUID? = null,
    @field:NotBlank @field:Size(max = StageDefinition.NAME_MAX_LENGTH) val name: String,
)

// 선발 일정이 가리키는 단계: 이 본문 selectionStages의 자리(index, 0부터)와 역할(STEP 진행 일시 · ANNOUNCEMENT 발표 예정일).
// 응답의 id는 읽지 않는다
data class StageRefRequest(@field:Min(0) val index: Int, val role: StageRole) {
    fun toDraft() = StageRefDraft(index, role)
}

// 일정 하나. id는 고칠 때 그 일정을 가리키고(그 행과 id가 남는다) 새 일정에는 넣지 않는다.
// from과 dateLabel 가운데 하나만 넣는다. statusOptions는 선발 과정(SELECTION)의 일정에만 넣는다
data class ScheduleRequest(
    val id: UUID? = null,
    val phase: SchedulePhase,
    @field:NotBlank @field:Size(max = Schedule.TITLE_MAX_LENGTH) val title: String,
    @field:Valid val from: MomentRequest? = null,
    @field:Valid val to: MomentRequest? = null,
    @field:Size(max = Schedule.DATE_LABEL_MAX_LENGTH) val dateLabel: String? = null,
    @field:Valid
    @field:Size(max = Schedule.MAX_STATUS_OPTION_COUNT)
    val statusOptions: List<StatusOptionRequest> = emptyList(),
    @field:Valid val place: PlaceRequest? = null,
    @field:Size(max = Activity.URL_MAX_LENGTH)
    @field:Pattern(regexp = Activity.URL_PATTERN)
    val onlineUrl: String? = null,
    @field:Valid val repeat: RepeatRequest? = null,
    @field:Valid val stage: StageRefRequest? = null,
) {
    fun toDraft() = ScheduleDraft(
        id = id,
        phase = phase,
        title = title,
        from = from?.toMoment(),
        to = to?.toMoment(),
        dateLabel = dateLabel,
        statusOptions = statusOptions.map { StatusOptionDraft(it.id, it.kind, it.label) },
        place = place?.toPlace(),
        onlineUrl = onlineUrl,
        repeat = repeat?.toRepeat(),
        stage = stage?.toDraft(),
    )
}

// 반복 규칙(docs/api/activity.md "반복"). 반복이 없으면 일정의 repeat를 빼거나 null로 둔다. 비운 칸은 시작 날짜를 따른다.
// 빈도별로 둘 수 있는 칸, 시작 날짜가 첫 회차인지는 Repeat·Schedule이 본다
data class RepeatRequest(
    val frequency: RepeatFrequency,
    @field:Min(1) @field:Max(Repeat.MAX_INTERVAL.toLong()) val interval: Int = 1,
    @field:Size(max = 7) val weekdays: List<DayOfWeek>? = null,
    @field:Valid val monthly: RepeatMonthlyRequest? = null,
    @field:Min(1) @field:Max(Repeat.MONTH_COUNT.toLong()) val month: Int? = null,
    @field:JsonFormat(lenient = OptBoolean.FALSE) val until: LocalDate? = null,
    @field:Min(1) @field:Max(Repeat.MAX_COUNT.toLong()) val count: Int? = null,
    @field:Size(max = Repeat.MAX_SKIP_DATE_COUNT) val skipDates: List<LocalDate>? = null,
) {
    fun toRepeat() = Repeat.create(
        frequency = frequency,
        interval = interval,
        weekdays = weekdays.orEmpty(),
        monthDay = monthly?.day,
        nth = monthly?.nth,
        nthWeekday = monthly?.weekday,
        month = month,
        until = until,
        count = count,
        skipDates = skipDates.orEmpty(),
    )
}

// 매월·매년의 날: 날짜(day) 또는 n째 주 요일(nth·weekday, 마지막 주는 nth -1) 가운데 하나
data class RepeatMonthlyRequest(
    @field:Min(1) @field:Max(Repeat.MAX_MONTH_DAY.toLong()) val day: Int? = null,
    val nth: Int? = null,
    val weekday: DayOfWeek? = null,
)

// 상태 선택지 하나. id는 고칠 때 그 선택지를 가리키고 새 선택지에는 넣지 않는다
data class StatusOptionRequest(
    val id: UUID? = null,
    val kind: StatusKind,
    @field:NotBlank @field:Size(max = StatusOption.LABEL_MAX_LENGTH) val label: String,
)

// 구분 묶음 하나(docs/api/activity.md "구분"). id는 고칠 때 그 묶음을 가리키고 새 묶음에는 넣지 않는다. 항목은 1개 이상
data class TrackGroupRequest(
    val id: UUID? = null,
    val label: TrackGroupLabel,
    @field:NotBlank @field:Size(max = TrackGroup.NAME_MAX_LENGTH) val name: String,
    val icon: TrackGroupIcon? = null,
    @field:Valid @field:Size(min = 1, max = TrackGroup.MAX_TRACK_COUNT) val tracks: List<TrackRequest>,
    // 참가자의 항목을 정하는 방식. 빼면 APPLY(지원할 때 고름, 지금까지의 구분)
    val mode: TrackMode = TrackMode.APPLY,
) {
    fun toDraft() = TrackGroupDraft(id, label, name, icon, tracks.map { it.toDraft() }, mode)
}

// 구분 항목 하나. overrides를 빼면 아무 칸도 덮어쓰지 않는다
data class TrackRequest(
    val id: UUID? = null,
    @field:NotBlank @field:Size(max = Track.NAME_MAX_LENGTH) val name: String,
    @field:Valid val overrides: TrackOverridesRequest? = null,
) {
    fun toDraft() = TrackDraft(id, name, (overrides ?: TrackOverridesRequest()).toDraft())
}

// 항목의 덮어쓰기. 빼거나 null인 칸은 덮어쓰지 않는다. 빈 값(참여비 "", 빈 목록, 칸이 모두 빈 장소, 양쪽 모두 모르는 기간)도
// 덮어쓰지 않는 것으로 저장한다. schedules는 그 항목 하나를 붙인 일정그룹의 일정이다(기본 일정에 더해진다)
data class TrackOverridesRequest(
    @field:Valid val place: PlaceRequest? = null,
    @field:Size(max = Activity.MAX_ELIGIBILITY_COUNT) val eligibility: List<String>? = null,
    @field:Size(max = Activity.MAX_ELIGIBILITY_COUNT) val preferredEligibility: List<String>? = null,
    @field:Size(max = Activity.FEE_MAX_LENGTH) val fee: String? = null,
    @field:Size(max = Activity.MAX_BENEFIT_COUNT) val benefits: List<String>? = null,
    @field:Valid val period: MomentRangeRequest? = null,
    @field:Valid
    @field:Size(max = TrackOverrides.MAX_SCHEDULE_COUNT)
    val schedules: List<TrackScheduleRequest> = emptyList(),
) {
    fun toDraft() = TrackOverridesDraft(
        place = place?.toPlace(),
        eligibility = eligibility,
        preferredEligibility = preferredEligibility,
        fee = fee,
        benefits = benefits,
        period = period?.toRange(),
        schedules = schedules.map { it.toDraft() },
    )
}

// 항목 일정 하나. 칸은 기본 일정(ScheduleRequest)과 같다. replaces(대신하는 기본 일정의 자리)는 이제 받지 않는다:
// 빼거나 null이어야 하고 값이 있으면 400이다(일정은 더하기만 한다).
// ScheduleRequest를 @JsonUnwrapped로 품지 않고 칸을 되풀이한 것은 Jackson이 생성자로 읽는 본문에서 그것을 받지 않아서다
data class TrackScheduleRequest(
    val id: UUID? = null,
    val phase: SchedulePhase,
    @field:NotBlank @field:Size(max = Schedule.TITLE_MAX_LENGTH) val title: String,
    @field:Valid val from: MomentRequest? = null,
    @field:Valid val to: MomentRequest? = null,
    @field:Size(max = Schedule.DATE_LABEL_MAX_LENGTH) val dateLabel: String? = null,
    @field:Valid
    @field:Size(max = Schedule.MAX_STATUS_OPTION_COUNT)
    val statusOptions: List<StatusOptionRequest> = emptyList(),
    @field:Min(0) val replaces: Int? = null,
    @field:Valid val place: PlaceRequest? = null,
    @field:Size(max = Activity.URL_MAX_LENGTH)
    @field:Pattern(regexp = Activity.URL_PATTERN)
    val onlineUrl: String? = null,
    @field:Valid val repeat: RepeatRequest? = null,
    @field:Valid val stage: StageRefRequest? = null,
) {
    fun toDraft() = TrackScheduleDraft(
        ScheduleRequest(id, phase, title, from, to, dateLabel, statusOptions, place, onlineUrl, repeat, stage)
            .toDraft(),
        replaces,
    )
}

// 트랙 설정 본문(PUT /v1/activities/{id}/track-settings, docs/api/activity.md "트랙 설정"). 통째로 바꾸기다: 빠진 묶음은 가리기를 끄고
// 빠진 항목은 정원을 비운다. 활동 응답의 trackGroups를 그대로 보내도 된다(다른 칸은 읽지 않는다)
data class TrackSettingsRequest(
    @field:Valid @field:Size(max = Activity.MAX_TRACK_GROUP_COUNT) val trackGroups: List<TrackGroupSettingRequest>,
) {
    fun toSettings() = trackGroups.map { group ->
        TrackGroupSetting(group.id, group.hideOtherTracks, group.tracks.associate { it.id to it.capacity })
    }
}

data class TrackGroupSettingRequest(
    val id: UUID,
    val hideOtherTracks: Boolean = false,
    @field:Valid @field:Size(max = TrackGroup.MAX_TRACK_COUNT) val tracks: List<TrackSettingRequest> = emptyList(),
)

data class TrackSettingRequest(
    val id: UUID,
    @field:Min(1) @field:Max(Joining.MAX_CAPACITY.toLong()) val capacity: Int? = null,
)

// 소개 글만 바꾸는 본문(PUT /v1/activities/{id}/description). 둘 다 빼면 소개를 지운다
data class ActivityDescriptionRequest(
    @field:Size(max = Activity.DESCRIPTION_MAX_LENGTH) val description: String? = null,
    @field:Size(max = Activity.URL_MAX_LENGTH)
    @field:Pattern(regexp = Activity.URL_PATTERN)
    val descriptionSourceUrl: String? = null,
)
