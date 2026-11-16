package io.wid.dearby.adaptor.web.v1.activities

import com.fasterxml.jackson.annotation.JsonUnwrapped
import io.wid.dearby.adaptor.web.v1.programs.ProgramResponse
import io.wid.dearby.application.activity.ActivityPage
import io.wid.dearby.application.activity.ActivitySummaryPage
import io.wid.dearby.application.activity.ActivitySummaryView
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.activity.TrackGroupSummary
import io.wid.dearby.application.activity.TrackSummary
import io.wid.dearby.domain.activity.JoinMode
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.activity.Repeat
import io.wid.dearby.domain.activity.RepeatFrequency
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.SelectionStage
import io.wid.dearby.domain.activity.StatusKind
import io.wid.dearby.domain.activity.Track
import io.wid.dearby.domain.activity.TrackConflict
import io.wid.dearby.domain.activity.TrackGroup
import io.wid.dearby.domain.activity.TrackGroupIcon
import io.wid.dearby.domain.activity.TrackGroupLabel
import io.wid.dearby.domain.activity.TrackMode
import io.wid.dearby.domain.activity.TrackSchedule
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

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
    val eligibility: List<String>, // 필수 조건
    val preferredEligibility: List<String>, // 우대 조건(#138). 없으면 빈 목록
    val fee: String?,
    val benefits: List<String>,
    val schedules: List<ScheduleResponse>,
    val trackGroups: List<TrackGroupResponse>,
    val trackConflicts: List<TrackConflictResponse>,
    val recruitmentStatus: RecruitmentStatus,
    val program: ProgramResponse,
    val joinMode: JoinMode, // 참여 방식(#117). 수집한 활동은 EXTERNAL
    val capacity: Int?, // 정원(앱 참여에만, 없으면 제한 없음)
    val minParticipants: Int?, // 최소 인원(앱 참여에만)
    val closedAt: OffsetDateTime?, // 개설자가 모집을 닫은 시각. 닫았으면 recruitmentStatus는 CLOSED
) {
    companion object {
        fun from(activityView: ActivityView) = with(activityView.activity) {
            val positions = schedules.mapIndexed { index, schedule -> schedule.id to index }.toMap()
            ActivityResponse(
                id = id,
                programId = programId,
                name = name,
                recruitment = MomentRangeResponse.from(recruitment),
                period = MomentRangeResponse.from(period),
                place = place,
                applyUrl = applyUrl,
                officialUrl = officialUrl,
                eligibility = eligibility,
                preferredEligibility = preferredEligibility,
                fee = fee,
                benefits = benefits,
                schedules = schedules.map(ScheduleResponse::from),
                trackGroups = trackGroups.map { TrackGroupResponse.from(it, positions) },
                trackConflicts = trackConflicts().map { TrackConflictResponse.from(it, positions) },
                recruitmentStatus = activityView.recruitmentStatus,
                program = ProgramResponse.from(activityView.program),
                joinMode = joining.mode,
                capacity = joining.capacity,
                minParticipants = joining.minParticipants,
                closedAt = closedAt,
            )
        }
    }
}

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
) {
    companion object {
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

// 일정 하나. id는 활동을 고쳐도 그대로다. from과 dateLabel 가운데 하나만 있다
data class ScheduleResponse(
    val id: UUID,
    val phase: SchedulePhase,
    val title: String,
    val from: MomentResponse?,
    val to: MomentResponse?,
    val dateLabel: String?,
    val statusOptions: List<StatusOptionResponse>,
    val place: Place?,
    val onlineUrl: String?,
    val repeat: RepeatResponse?,
    val occurrences: List<OccurrenceResponse>?,
) {
    companion object {
        // 펼친 회차: 오늘(서울)까지 끝나지 않았고 오늘부터 OCCURRENCE_DAYS일 안에 시작하는 회차, OCCURRENCE_LIMIT개까지.
        // 그보다 먼 회차와 지난 회차는 화면이 repeat로 펼친다(docs/api/activity.md "펼친 회차")
        private const val OCCURRENCE_DAYS = 92L
        private const val OCCURRENCE_LIMIT = 100
        private val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

        fun from(schedule: Schedule) = with(schedule) {
            ScheduleResponse(
                id = id,
                phase = phase,
                title = title,
                from = from?.let(MomentResponse::from),
                to = to?.let(MomentResponse::from),
                dateLabel = dateLabel,
                statusOptions = statusOptions.map { StatusOptionResponse(it.id, it.kind, it.label) },
                place = place,
                onlineUrl = onlineUrl,
                repeat = repeat?.let(RepeatResponse::from),
                occurrences = repeat?.let {
                    val today = LocalDate.now(SEOUL)
                    occurrences(today)
                        .takeWhile { it.from.date < today.plusDays(OCCURRENCE_DAYS) }
                        .take(OCCURRENCE_LIMIT)
                        .map { OccurrenceResponse(MomentResponse.from(it.from), it.to?.let(MomentResponse::from)) }
                        .toList()
                },
            )
        }
    }
}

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
data class OccurrenceResponse(val from: MomentResponse, val to: MomentResponse?)

// 상태 선택지 하나. id는 활동을 고쳐도 그대로다
data class StatusOptionResponse(val id: UUID, val kind: StatusKind, val label: String)

// 구분 묶음 하나. 순서가 해석의 순서다(같은 칸을 덮어쓰면 뒤 묶음이 이긴다). icon은 없으면 null이다
data class TrackGroupResponse(
    val id: UUID,
    val label: TrackGroupLabel,
    val name: String,
    val icon: TrackGroupIcon?,
    val tracks: List<TrackResponse>,
    val mode: TrackMode, // 참가자의 항목을 정하는 방식(PICK · APPLY · ASSIGN)
) {
    companion object {
        fun from(group: TrackGroup, positions: Map<UUID, Int>) = TrackGroupResponse(
            id = group.id,
            label = group.label,
            name = group.name,
            icon = group.icon,
            tracks = group.tracks.map { TrackResponse.from(it, positions) },
            mode = group.mode,
        )
    }
}

// 구분 항목 하나와 그 덮어쓰기
data class TrackResponse(val id: UUID, val name: String, val overrides: TrackOverridesResponse) {
    companion object {
        fun from(track: Track, positions: Map<UUID, Int>) = with(track.overrides) {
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
                    schedules = schedules.map { TrackScheduleResponse.from(it, positions) },
                    skips = skips.map { positions.getValue(it) },
                    skipScheduleIds = skips,
                ),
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
    val skips: List<Int>, // 건너뛰는 기본 일정의 자리(schedules의 0부터)
    val skipScheduleIds: List<UUID>, // 같은 일정의 id
)

// 항목 일정 하나. 칸은 기본 일정과 같고, 대신하는 기본 일정을 그 자리(replaces, schedules의 0부터)와
// id(replacesScheduleId)로 함께 싣는다. 더하는 일정이면 둘 다 null이다
data class TrackScheduleResponse(
    @get:JsonUnwrapped val schedule: ScheduleResponse,
    val replaces: Int?,
    val replacesScheduleId: UUID?,
    val alsoTrackIds: List<UUID>, // 짝지은 항목(함께 골라야 이 일정이 쓰인다). 없으면 빈 목록
) {
    companion object {
        fun from(trackSchedule: TrackSchedule, positions: Map<UUID, Int>) = TrackScheduleResponse(
            schedule = ScheduleResponse.from(trackSchedule.schedule),
            replaces = trackSchedule.replaces?.let { positions.getValue(it) },
            replacesScheduleId = trackSchedule.replaces,
            alsoTrackIds = trackSchedule.alsoTrackIds,
        )
    }
}

// 같은 칸을 서로 다른 묶음의 항목이 덮어쓰는 곳(관리 화면의 경고, 저장은 막지 않는다). field는 덮어쓰기의 칸 이름이고
// 일정이면 "schedules"와 그 기본 일정의 자리·id다. trackIds는 그 칸을 덮어쓰는 항목들(묶음 순서)이다
data class TrackConflictResponse(
    val field: String,
    val replaces: Int?,
    val replacesScheduleId: UUID?,
    val trackIds: List<UUID>,
) {
    companion object {
        fun from(conflict: TrackConflict, positions: Map<UUID, Int>) = TrackConflictResponse(
            field = conflict.field?.key ?: "schedules",
            replaces = conflict.replaces?.let { positions.getValue(it) },
            replacesScheduleId = conflict.replaces,
            trackIds = conflict.trackIds,
        )
    }
}

// 프로그램별 목록 응답. totalCount는 쪽과 관계없이 그 프로그램에 딸린 활동 수
data class ActivityListResponse(val items: List<ActivityResponse>, val totalCount: Int) {
    companion object {
        fun from(activityPage: ActivityPage) =
            ActivityListResponse(activityPage.activities.map(ActivityResponse::from), activityPage.totalCount)
    }
}

// 선발 단계 하나(docs/api/participation.md "선발 단계 묶기"): 진행 막대의 한 칸이고 날짜 목록의 한 줄이다.
// id는 그 단계의 마지막 일정의 id, name은 첫 진행 일정의 제목(진행이 없으면 발표의 제목)이다.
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
