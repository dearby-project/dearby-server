package io.wid.dearby.adaptor.web.v1.activities

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonUnwrapped
import io.wid.dearby.adaptor.web.v1.programs.ProgramResponse
import io.wid.dearby.application.activity.ActivityPage
import io.wid.dearby.application.activity.ActivitySummaryPage
import io.wid.dearby.application.activity.ActivitySummaryView
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.activity.TrackGroupSummary
import io.wid.dearby.application.activity.TrackSummary
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.JoinMode
import io.wid.dearby.domain.activity.LinkViewer
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Occurrence
import io.wid.dearby.domain.activity.OccurrenceChange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.activity.Repeat
import io.wid.dearby.domain.activity.RepeatFrequency
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.SelectionStage
import io.wid.dearby.domain.activity.StageRole
import io.wid.dearby.domain.activity.StatusKind
import io.wid.dearby.domain.activity.Track
import io.wid.dearby.domain.activity.TrackConflict
import io.wid.dearby.domain.activity.TrackGroup
import io.wid.dearby.domain.activity.TrackGroupIcon
import io.wid.dearby.domain.activity.TrackGroupLabel
import io.wid.dearby.domain.activity.TrackMode
import io.wid.dearby.domain.activity.linkVisibleSchedules
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.roundToLong

// 활동 하나(조회·만들기·고치기 응답과 관리 목록의 항목이 같은 모양이다). 날짜·시각은 한국 시각이다.
// recruitmentStatus는 응답을 만든 시각의 모집 상태이고 program은 딸린 프로그램의 요약(ProgramResponse, 조직 사슬·활동 개수 포함)이다(#97).
// D-day는 싣지 않는다(화면이 recruitment로 센다). 구분(trackGroups)은 기본값과 덮어쓰기를 그대로 싣고 고른 항목으로 해석한 값은
// 싣지 않는다(앱이 계산한다, #96). trackConflicts는 관리 화면의 경고라 앱은 무시해도 된다
data class ActivityResponse(
    val id: UUID,
    val programId: UUID,
    val name: String,
    val recruitment: MomentRangeResponse,
    val period: MomentRangeResponse,
    val place: Place?,
    val applyUrl: String?,
    val officialUrl: String?,
    val description: String?, // 소개 글(여러 줄, 없으면 null)
    val descriptionSourceUrl: String?, // 소개의 원문 주소
    val eligibility: List<String>, // 필수 조건
    val preferredEligibility: List<String>, // 우대 조건(#138). 없으면 빈 목록
    val fee: String?,
    val benefits: List<String>,
    val schedules: List<ScheduleResponse>, // 기본 일정: 항목을 붙이지 않은 일정그룹의 일정
    val trackGroups: List<TrackGroupResponse>,
    val scheduleGroups: List<ScheduleGroupResponse>, // 항목을 둘 이상 붙인 일정그룹(하나를 붙인 그룹은 그 항목의 overrides.schedules)
    val selectionStages: List<SelectionStageDefinitionResponse>, // 선발 단계의 순서와 이름(적지 않았으면 빈 목록)
    val trackConflicts: List<TrackConflictResponse>,
    val recruitmentStatus: RecruitmentStatus,
    val program: ProgramResponse,
    val joinMode: JoinMode, // 참여 방식(#117). 수집한 활동은 EXTERNAL
    val capacity: Int?, // 정원(앱 참여에만, 없으면 제한 없음)
    val minParticipants: Int?, // 최소 인원(앱 참여에만)
    val closedAt: OffsetDateTime?, // 개설자가 모집을 닫은 시각. 닫았으면 recruitmentStatus는 CLOSED
    // 접속 링크 "모두에게 공개"(docs/api/activity.md "접속 링크 공개"). false면 일정 · 회차의 onlineUrl은 볼 수 있는 사람에게만 실린다
    val onlineLinksPublic: Boolean,
    // 자동 수집의 출처(docs/api/activity.md "수집한 정보"): 출처 페이지와 수집 시각. 자동 수집이 반영하지 않은 활동은 null
    val collected: CollectionSourceResponse?,
    // 고른 관련 활동(docs/api/activity.md "관련 활동"). 한 건 조회(GET /v1/activities/{id})에만 싣고 다른 응답은 null이다
    val related: RelatedActivityResponse? = null,
) {
    companion object {
        // fullTracks는 정원이 찬 트랙(활동 한 건 조회만 센다, null이면 세지 않은 응답이라 항목의 full이 null).
        // links는 응답을 받는 사람(접속 링크를 볼 수 있는지, docs/api/activity.md "접속 링크 공개"). 만들기 · 고치기 응답은 고칠 수 있는
        // 사람만 받으므로 EDITOR(모두 싣는다)다
        fun from(activityView: ActivityView, links: LinkViewer, fullTracks: Set<UUID>? = null) =
            with(activityView.activity) {
                val stageIndexes = stages.mapIndexed { index, stage -> stage.id to index }.toMap()
                val visible = linkVisibleSchedules(links)
                ActivityResponse(
                    id = id,
                    programId = programId,
                    name = name,
                    recruitment = MomentRangeResponse.from(recruitment),
                    period = MomentRangeResponse.from(period),
                    place = place,
                    applyUrl = applyUrl,
                    officialUrl = officialUrl,
                    description = description,
                    descriptionSourceUrl = descriptionSourceUrl,
                    eligibility = eligibility,
                    preferredEligibility = preferredEligibility,
                    fee = fee,
                    benefits = benefits,
                    schedules = schedules.map { ScheduleResponse.from(it, it.id in visible, stageIndexes) },
                    trackGroups = trackGroups.map {
                        TrackGroupResponse.from(it, this, stageIndexes, visible, fullTracks)
                    },
                    scheduleGroups = scheduleGroups.filter { it.target.trackIds.size > 1 }.map { group ->
                        ScheduleGroupResponse(
                            group.id,
                            group.target.trackIds,
                            group.schedules.map { ScheduleResponse.from(it, it.id in visible, stageIndexes) },
                        )
                    },
                    selectionStages = stages.map { SelectionStageDefinitionResponse(it.id, it.name) },
                    trackConflicts = trackConflicts().map(TrackConflictResponse::from),
                    recruitmentStatus = activityView.recruitmentStatus,
                    program = ProgramResponse.from(activityView.program),
                    joinMode = joining.mode,
                    capacity = joining.capacity,
                    minParticipants = joining.minParticipants,
                    closedAt = closedAt,
                    onlineLinksPublic = onlineLinksPublic,
                    collected = collectionSource?.let { CollectionSourceResponse(it.sourceUrl, it.collectedAt) },
                )
            }
    }
}

// 활동의 수집 출처: sourceUrl은 마지막으로 반영하거나 같다고 확인한 수집 결과의 출처 페이지, collectedAt은 그 결과를 수집한 시각(UTC)
data class CollectionSourceResponse(val sourceUrl: String, val collectedAt: OffsetDateTime)

// 공개 목록(GET /v1/activities)의 항목(#97): 목록 행에 보이는 만큼. 일정·자격(필수·우대)·참여비·혜택·링크·trackConflicts는 싣지 않는다(상세에서).
// 구분은 묶음과 항목 이름, 항목이 덮어쓴 장소만 싣는다(상세의 trackGroups와 다른 모양이다: 항목에 overrides 대신 place)
data class ActivitySummaryResponse(
    val id: UUID,
    val programId: UUID,
    val name: String,
    val recruitment: MomentRangeResponse,
    val period: MomentRangeResponse,
    val place: Place?,
    val trackGroups: List<TrackGroupSummaryResponse>,
    val recruitmentStatus: RecruitmentStatus,
    val program: ProgramResponse,
    val joinMode: JoinMode, // 참여 방식(상세와 같은 값)
    val capacity: Int?, // 정원(앱 참여에만, 없으면 제한 없음)
    val closedAt: OffsetDateTime?, // 개설자가 모집을 닫은 시각
    val description: String?, // 소개 글(상세와 같은 값)
    val descriptionSourceUrl: String?,
    // 반경 거르기(near · nearOrganizationId)일 때만: 기준점에서 가장 가까운 활동 위치까지의 거리(km, 소수 첫째 자리). 아니면 칸이 없다
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val distanceKm: Double? = null,
) {
    companion object {
        private const val METERS_PER_TENTH_KM = 100.0
        private const val TENTHS_PER_KM = 10.0

        // 활동 하나를 목록 행의 모양으로 줄인다(내 활동 응답의 activity, #104)
        fun from(view: ActivityView) = with(view.activity) {
            ActivitySummaryResponse(
                id = id,
                programId = programId,
                name = name,
                recruitment = MomentRangeResponse.from(recruitment),
                period = MomentRangeResponse.from(period),
                place = place,
                trackGroups = trackGroups.map { group ->
                    TrackGroupSummaryResponse(
                        group.id,
                        group.label,
                        group.name,
                        group.icon,
                        group.tracks.map { TrackSummary(it.id, it.name, it.overrides.place) },
                    )
                },
                recruitmentStatus = view.recruitmentStatus,
                program = ProgramResponse.from(view.program),
                joinMode = joining.mode,
                capacity = joining.capacity,
                closedAt = closedAt,
                description = description,
                descriptionSourceUrl = descriptionSourceUrl,
            )
        }

        fun from(view: ActivitySummaryView) = with(view.activity) {
            ActivitySummaryResponse(
                id = id,
                programId = programId,
                name = name,
                recruitment = MomentRangeResponse.from(recruitment),
                period = MomentRangeResponse.from(period),
                place = place,
                trackGroups = trackGroups.map(TrackGroupSummaryResponse::from),
                recruitmentStatus = view.recruitmentStatus,
                program = ProgramResponse.from(view.program),
                joinMode = joinMode,
                capacity = capacity,
                closedAt = closedAt,
                description = description,
                descriptionSourceUrl = descriptionSourceUrl,
                distanceKm = distanceMeters?.let { (it / METERS_PER_TENTH_KM).roundToLong() / TENTHS_PER_KM },
            )
        }
    }
}

// 목록의 구분 묶음. 칸은 상세의 묶음과 같고 항목만 줄였다
data class TrackGroupSummaryResponse(
    val id: UUID,
    val label: TrackGroupLabel,
    val name: String,
    val icon: TrackGroupIcon?,
    val tracks: List<TrackSummary>,
) {
    companion object {
        fun from(group: TrackGroupSummary) =
            TrackGroupSummaryResponse(group.id, group.label, group.name, group.icon, group.tracks)
    }
}

// 공개 목록 응답. totalCount는 쪽과 관계없이 조건에 맞는 활동 수
data class ActivitySummaryListResponse(val items: List<ActivitySummaryResponse>, val totalCount: Int) {
    companion object {
        fun from(page: ActivitySummaryPage) =
            ActivitySummaryListResponse(page.activities.map(ActivitySummaryResponse::from), page.totalCount)
    }
}

// 날짜와 시각. time은 HH:mm이고 시각을 모르면 null이다
data class MomentResponse(val date: LocalDate, val time: String?) {
    companion object {
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")

        fun from(moment: Moment) = MomentResponse(moment.date, moment.time?.format(TIME))
    }
}

// 모집 기간·활동 기간. 모르는 쪽은 null이다(칸은 늘 있다)
data class MomentRangeResponse(val from: MomentResponse?, val to: MomentResponse?) {
    companion object {
        fun from(range: MomentRange) =
            MomentRangeResponse(range.from?.let(MomentResponse::from), range.to?.let(MomentResponse::from))
    }
}

// 일정 하나. id는 활동을 고쳐도 그대로다. from과 dateLabel 가운데 하나만 있다.
// online은 접속 링크가 있는지이고 onlineUrl은 그 링크를 볼 수 있는 사람에게만 실린다(docs/api/activity.md "접속 링크 공개").
// 볼 수 없는 사람에게는 online이 true이고 onlineUrl이 null이다(화면은 "온라인"이라고만 보인다)
data class ScheduleResponse(
    val id: UUID,
    val phase: SchedulePhase,
    val title: String,
    val from: MomentResponse?,
    val to: MomentResponse?,
    val dateLabel: String?,
    val statusOptions: List<StatusOptionResponse>,
    val place: Place?,
    val online: Boolean,
    val onlineUrl: String?,
    val repeat: RepeatResponse?,
    val occurrences: List<OccurrenceResponse>?,
    val stage: StageRefResponse?, // 선발 단계를 적은 활동의 선발 일정이 가리키는 단계. 그 밖에는 null
    val makeup: Boolean = false, // 보강 표시(docs/api/activity.md "쉬는 날과 회차 예외")
    val exceptions: List<OccurrenceChangeResponse> = emptyList(), // 반복 일정의 "이 일정만" 고치거나 취소한 회차(날짜 순)
    // 그 항목만의 원문 링크(수집한 일정, docs/api/activity.md "수집한 정보"). 없으면 null: 화면은 활동의 출처 링크로 보낸다
    val sourceUrl: String? = null,
) {
    companion object {
        // 펼친 회차: 오늘(서울)까지 끝나지 않았고 오늘부터 OCCURRENCE_DAYS일 안에 시작하는 회차, OCCURRENCE_LIMIT개까지.
        // 그보다 먼 회차와 지난 회차는 화면이 repeat로 펼친다(docs/api/activity.md "펼친 회차")
        private const val OCCURRENCE_DAYS = 92L
        private const val OCCURRENCE_LIMIT = 100
        private val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

        // linkVisible은 받는 사람이 이 일정의 접속 링크를 볼 수 있는지(Activity.linkVisibleSchedules). 회차 · 회차 예외의 링크도 같다.
        // stageIndexes는 활동의 선발 단계 id → 자리(selectionStages의 0부터)
        fun from(schedule: Schedule, linkVisible: Boolean, stageIndexes: Map<UUID, Int> = emptyMap()) = with(schedule) {
            ScheduleResponse(
                id = id,
                phase = phase,
                title = title,
                from = from?.let(MomentResponse::from),
                to = to?.let(MomentResponse::from),
                dateLabel = dateLabel,
                statusOptions = statusOptions.map { StatusOptionResponse(it.id, it.kind, it.label) },
                place = place,
                online = onlineUrl != null,
                onlineUrl = onlineUrl.takeIf { linkVisible },
                repeat = repeat?.let(RepeatResponse::from),
                occurrences = repeat?.let {
                    val today = LocalDate.now(SEOUL)
                    occurrences(today)
                        .takeWhile { it.from.date < today.plusDays(OCCURRENCE_DAYS) }
                        .take(OCCURRENCE_LIMIT)
                        .map { OccurrenceResponse.from(it, linkVisible) }
                        .toList()
                },
                stage = stage?.let { StageRefResponse(it.stageId, stageIndexes[it.stageId], it.role) },
                makeup = exceptions.makeup,
                exceptions = exceptions.changes.values.sortedBy { it.date }
                    .map { OccurrenceChangeResponse.from(it, linkVisible) },
                sourceUrl = sourceUrl,
            )
        }
    }
}

// 일정이 가리키는 선발 단계: 단계의 id와 자리(활동 응답 selectionStages의 0부터, 요청은 이 자리로 가리킨다), 역할
data class StageRefResponse(val id: UUID, val index: Int?, val role: StageRole)

// 항목을 둘 이상 붙인 일정그룹 하나. 서로 다른 구분의 항목은 "그리고", 같은 구분의 항목은 "또는"으로 읽는다
data class ScheduleGroupResponse(val id: UUID, val trackIds: List<UUID>, val schedules: List<ScheduleResponse>)

// 선발 단계 하나(순서는 목록 순서)
data class SelectionStageDefinitionResponse(val id: UUID, val name: String)

// 반복 규칙. 요청과 같은 모양이고 비운 칸은 null·빈 목록이다(시작 날짜를 따른다)
data class RepeatResponse(
    val frequency: RepeatFrequency,
    val interval: Int,
    val weekdays: List<DayOfWeek>,
    val monthly: RepeatMonthlyResponse?,
    val month: Int?,
    val until: LocalDate?,
    val count: Int?,
    val skipDates: List<LocalDate>,
) {
    companion object {
        fun from(repeat: Repeat) = with(repeat) {
            RepeatResponse(
                frequency = frequency,
                interval = interval,
                weekdays = weekdays,
                monthly = when {
                    monthDay != null -> RepeatMonthlyResponse(monthDay, null, null)
                    nth != null -> RepeatMonthlyResponse(null, nth, nthWeekday)
                    else -> null
                },
                month = month,
                until = until,
                count = count,
                skipDates = skipDates,
            )
        }
    }
}

// 매월·매년의 날: day나 nth·weekday 가운데 한쪽만 값이 있다
data class RepeatMonthlyResponse(val day: Int?, val nth: Int?, val weekday: DayOfWeek?)

// 펼친 회차 하나. to는 일정에 끝이 있을 때만 있다
// 회차 하나. 고친 회차("이 일정만")는 changed가 true이고 바꾼 시각이 from · to에, 바꾼 제목 · 장소 · 접속 링크가 title · place · onlineUrl에
// 있다(바꾸지 않은 칸은 null이라 일정의 값을 쓴다). 취소한 회차와 쉬는 날의 회차는 목록에 없다.
// online은 이 회차만 접속 링크를 바꿨는지이고 onlineUrl은 볼 수 있는 사람에게만 실린다(일정의 online · onlineUrl과 같은 규칙)
data class OccurrenceResponse(
    val from: MomentResponse,
    val to: MomentResponse?,
    val changed: Boolean = false,
    val title: String? = null,
    val place: Place? = null,
    val online: Boolean = false,
    val onlineUrl: String? = null,
) {
    companion object {
        fun from(occurrence: Occurrence, linkVisible: Boolean) = OccurrenceResponse(
            MomentResponse.from(occurrence.from),
            occurrence.to?.let(MomentResponse::from),
            occurrence.change != null,
            occurrence.change?.title,
            occurrence.change?.place,
            occurrence.change?.onlineUrl != null,
            occurrence.change?.onlineUrl?.takeIf { linkVisible },
        )
    }
}

// 회차 예외 하나: 원래 시작 날짜, 취소했는지, 바꾼 값(바꾸지 않은 칸은 null). 시각은 "HH:mm".
// online은 접속 링크를 바꿨는지이고 onlineUrl은 볼 수 있는 사람에게만 실린다(일정과 같은 규칙)
data class OccurrenceChangeResponse(
    val date: LocalDate,
    val cancelled: Boolean,
    val title: String?,
    val fromTime: String?,
    val toTime: String?,
    val place: Place?,
    val online: Boolean,
    val onlineUrl: String?,
) {
    companion object {
        private val TIME = java.time.format.DateTimeFormatter.ofPattern("HH:mm")

        fun from(change: OccurrenceChange, linkVisible: Boolean) = OccurrenceChangeResponse(
            change.date,
            change.cancelled,
            change.title,
            change.fromTime?.format(TIME),
            change.toTime?.format(TIME),
            change.place,
            change.onlineUrl != null,
            change.onlineUrl?.takeIf { linkVisible },
        )
    }
}

// 상태 선택지 하나. id는 활동을 고쳐도 그대로다
data class StatusOptionResponse(val id: UUID, val kind: StatusKind, val label: String)

// 구분 묶음 하나. 순서가 해석의 순서다(같은 칸을 덮어쓰면 뒤 묶음이 이긴다). icon은 없으면 null이다.
// mode는 참가자의 항목을 정하는 방식이다(PICK 골라 담기 · APPLY 지원할 때 고름 · ASSIGN 호스트가 배정)
data class TrackGroupResponse(
    val id: UUID,
    val label: TrackGroupLabel,
    val name: String,
    val icon: TrackGroupIcon?,
    val mode: TrackMode,
    val tracks: List<TrackResponse>,
    // 다른 트랙의 일정 가리기(트랙 설정, docs/api/activity.md "트랙 설정"). 활동 본문(PUT)은 이 칸을 읽지 않는다
    val hideOtherTracks: Boolean,
) {
    companion object {
        // visible은 받는 사람이 접속 링크를 볼 수 있는 일정의 id
        fun from(
            group: TrackGroup,
            activity: Activity,
            stageIndexes: Map<UUID, Int>,
            visible: Set<UUID>,
            fullTracks: Set<UUID>? = null,
        ) = TrackGroupResponse(
            id = group.id,
            label = group.label,
            name = group.name,
            icon = group.icon,
            mode = group.mode,
            tracks = group.tracks.map { TrackResponse.from(it, activity, stageIndexes, visible, fullTracks) },
            hideOtherTracks = group.hideOtherTracks,
        )
    }
}

// 구분 항목 하나와 그 덮어쓰기. capacity는 트랙별 정원(트랙 설정, 없으면 null). 활동 본문(PUT)은 이 칸을 읽지 않는다
// full은 정원이 찼는지(트랙 정원을 둔 항목만 true일 수 있다). 활동 한 건 조회에만 싣고 다른 응답은 null이다. 확정된 수는 싣지 않는다
data class TrackResponse(
    val id: UUID,
    val name: String,
    val overrides: TrackOverridesResponse,
    val capacity: Int?,
    val full: Boolean? = null,
) {
    companion object {
        // overrides.schedules는 이 항목 하나만 붙인 일정그룹의 일정이다(replaces는 늘 null)
        fun from(
            track: Track,
            activity: Activity,
            stageIndexes: Map<UUID, Int>,
            visible: Set<UUID>,
            fullTracks: Set<UUID>? = null,
        ) = with(track.overrides) {
            TrackResponse(
                id = track.id,
                name = track.name,
                overrides = TrackOverridesResponse(
                    place = place,
                    eligibility = eligibility,
                    preferredEligibility = preferredEligibility,
                    fee = fee,
                    benefits = benefits,
                    period = period?.let(MomentRangeResponse::from),
                    schedules = activity.schedulesOf(track.id).map {
                        TrackScheduleResponse(ScheduleResponse.from(it, it.id in visible, stageIndexes), null, null)
                    },
                ),
                capacity = track.capacity,
                full = fullTracks?.let { track.capacity != null && track.id in it },
            )
        }
    }
}

// 항목의 덮어쓰기. null인 칸은 덮어쓰지 않는다(기본값을 따른다). null이 아닌 값은 비어 있지 않다. schedules는 늘 목록이다
data class TrackOverridesResponse(
    val place: Place?,
    val eligibility: List<String>?,
    val preferredEligibility: List<String>?,
    val fee: String?,
    val benefits: List<String>?,
    val period: MomentRangeResponse?,
    val schedules: List<TrackScheduleResponse>,
)

// 항목 일정 하나. 칸은 기본 일정과 같다. 일정은 더하기만 하므로 replaces · replacesScheduleId는 늘 null이다
// (칸은 옛 클라이언트가 읽으므로 남긴다)
data class TrackScheduleResponse(
    @get:JsonUnwrapped val schedule: ScheduleResponse,
    val replaces: Int?,
    val replacesScheduleId: UUID?,
)

// 같은 칸을 서로 다른 묶음의 항목이 덮어쓰는 곳(관리 화면의 경고, 저장은 막지 않는다). field는 덮어쓰기의 칸 이름이다.
// 일정은 더하기만 하므로 "schedules" 충돌은 이제 없고 replaces · replacesScheduleId는 늘 null이다. trackIds는 그 칸을 덮어쓰는 항목들(묶음 순서)이다
data class TrackConflictResponse(
    val field: String,
    val replaces: Int?,
    val replacesScheduleId: UUID?,
    val trackIds: List<UUID>,
) {
    companion object {
        fun from(conflict: TrackConflict) = TrackConflictResponse(conflict.field.key, null, null, conflict.trackIds)
    }
}

// 프로그램별 목록 응답. totalCount는 쪽과 관계없이 그 프로그램에 딸린 활동 수
data class ActivityListResponse(val items: List<ActivityResponse>, val totalCount: Int) {
    companion object {
        // links는 활동마다 받는 사람(프로그램별 목록은 토큰 없이도 부른다)
        fun from(activityPage: ActivityPage, links: (ActivityView) -> LinkViewer) = ActivityListResponse(
            activityPage.activities.map { ActivityResponse.from(it, links(it)) },
            activityPage.totalCount,
        )
    }
}

// 선발 단계 하나(docs/api/participation.md "선발 단계 묶기"): 진행 막대의 한 칸이고 날짜 목록의 한 줄이다.
// 선발 단계를 적은 활동이면 id · name은 그 단계의 것이고, 아니면 id는 그 단계의 마지막 일정의 id, name은 첫 진행 일정의 제목
// (진행이 없으면 발표의 제목)이다.
// steps는 진행 일정들(시험 날 · 면접 기간, 없으면 빈 목록), announcement는 발표(없으면 null)다
data class SelectionStageResponse(
    val id: UUID,
    val name: String,
    val steps: List<StageScheduleResponse>,
    val announcement: StageScheduleResponse?,
) {
    companion object {
        fun from(stage: SelectionStage, datesHidden: Boolean = false) = SelectionStageResponse(
            stage.id,
            stage.name,
            stage.steps.map { StageScheduleResponse.from(it, datesHidden) },
            stage.announcement?.let { StageScheduleResponse.from(it, datesHidden) },
        )
    }
}

// 단계에 든 일정의 날짜 줄: 일정 id(schedules에서 같은 id로 장소 · 링크 · 선택지를 찾는다)와 제목, 날짜(없으면 글자 날짜)
data class StageScheduleResponse(
    val scheduleId: UUID,
    val title: String,
    val from: MomentResponse?,
    val to: MomentResponse?,
    val dateLabel: String?,
) {
    companion object {
        // datesHidden이면 날짜를 싣지 않는다(구분을 골라야 일정이 보이는 활동에서 고르기 전)
        fun from(schedule: Schedule, datesHidden: Boolean = false) = with(schedule) {
            if (datesHidden) {
                StageScheduleResponse(id, title, null, null, null)
            } else {
                StageScheduleResponse(
                    id,
                    title,
                    from?.let(MomentResponse::from),
                    to?.let(MomentResponse::from),
                    dateLabel,
                )
            }
        }
    }
}
