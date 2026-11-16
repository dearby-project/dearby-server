package io.wid.dearby.adaptor.web.v1.myactivities

import com.fasterxml.jackson.annotation.JsonUnwrapped
import io.wid.dearby.adaptor.web.v1.activities.ActivitySummaryResponse
import io.wid.dearby.adaptor.web.v1.activities.MomentRangeResponse
import io.wid.dearby.adaptor.web.v1.activities.MomentResponse
import io.wid.dearby.adaptor.web.v1.activities.ScheduleResponse
import io.wid.dearby.adaptor.web.v1.activities.SelectionStageResponse
import io.wid.dearby.application.participation.ParticipationPage
import io.wid.dearby.application.participation.ParticipationView
import io.wid.dearby.application.participation.ProfileActivities
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.StatusKind
import io.wid.dearby.domain.participation.ApprovalStatus
import io.wid.dearby.domain.participation.CompletionSource
import io.wid.dearby.domain.participation.EndReason
import io.wid.dearby.domain.participation.NextEvent
import io.wid.dearby.domain.participation.NextEventType
import io.wid.dearby.domain.participation.ParticipationState
import io.wid.dearby.domain.participation.ParticipationStatus
import io.wid.dearby.domain.participation.RecordedStatus
import io.wid.dearby.domain.participation.SaveType
import io.wid.dearby.domain.participation.SelectionProgress
import io.wid.dearby.domain.participation.SelectionStatus
import io.wid.dearby.domain.participation.StageDate
import io.wid.dearby.domain.participation.StageDateKind
import io.wid.dearby.domain.participation.StageStatus
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

// 내 활동 하나(docs/api/participation.md "내 활동"): 참가 기록과 지금 시각으로 계산한 상태, 고른 구분으로 해석한 값, 그 활동의 요약.
// status·selectionStatus·endReason·next·date는 저장한 값이 아니라 사용자가 남긴 기록과 날짜로 응답을 만들 때 정한 것이다.
// 모두 사용자가 스스로 남긴 기록이고 주최 측 확인이 아니다. trackIds는 지금 그 활동에 있는 고른 항목(묶음 순서)이다
// 수료: 표시한 시각과 누가 남겼는지(HOST 호스트 · SELF 본인 기록, 화면은 SELF에 "본인이 기록함"을 붙인다)
data class CompletionResponse(val completedAt: OffsetDateTime, val recordedBy: CompletionSource)

data class MyActivityResponse(
    val activityId: UUID,
    val saveType: SaveType,
    val trackIds: List<UUID>,
    val savedAt: OffsetDateTime,
    val status: ParticipationStatus?,
    val selectionStatus: SelectionStatus?,
    val endReason: EndReason?,
    val currentStageId: UUID?,
    val next: NextEventResponse?,
    val date: LocalDate,
    val resolved: ResolvedResponse,
    val activity: ActivitySummaryResponse,
    val approvalStatus: ApprovalStatus?, // 앱 참여 신청의 상태(#117). 신청이 아닌 본인 기록이면 null
    val selection: SelectionProgressResponse, // 선발 단계와 단계마다 내 상태(진행 막대 · 날짜 목록)
    val completion: CompletionResponse?, // 수료(docs/api/participation.md "수료"). 참가자이고 수료로 표시됐을 때만
    val teamId: UUID? = null, // 팀으로 지원했으면 그 팀(docs/api/team.md "팀으로 지원하기")
) {
    companion object {
        fun from(view: ParticipationView) = with(view.state) {
            MyActivityResponse(
                activityId = view.participation.activityId,
                saveType = view.participation.saveType,
                trackIds = resolved.tracks.map { it.id },
                savedAt = view.participation.savedAt,
                status = status,
                selectionStatus = selectionStatus,
                endReason = endReason,
                currentStageId = currentStageId,
                next = next?.let(NextEventResponse::from),
                date = date,
                resolved = ResolvedResponse.from(this),
                activity = ActivitySummaryResponse.from(view.activity),
                approvalStatus = view.participation.application?.status,
                selection = SelectionProgressResponse.from(selection),
                completion = view.participation.completion?.takeIf { participant }?.let {
                    CompletionResponse(it.completedAt, it.source)
                },
                teamId = view.participation.teamId,
            )
        }
    }
}

// 다음 일정: 종류와, 일정이면 그 id(resolved.schedules에서 찾는다), 날짜와 시각
data class NextEventResponse(val type: NextEventType, val scheduleId: UUID?, val at: MomentResponse) {
    companion object {
        fun from(next: NextEvent) = NextEventResponse(next.type, next.scheduleId, MomentResponse.from(next.at))
    }
}

// 고른 구분으로 해석한 값(docs/api/activity.md "해석 규칙"을 서버가 계산한 것). 고르지 않았으면 활동의 기본값 그대로다
data class ResolvedResponse(
    val place: Place?,
    val eligibility: List<String>,
    val preferredEligibility: List<String>,
    val fee: String?,
    val benefits: List<String>,
    val period: MomentRangeResponse,
    val schedules: List<ResolvedScheduleResponse>,
) {
    companion object {
        fun from(state: ParticipationState) = with(state.resolved) {
            ResolvedResponse(
                place = place,
                eligibility = eligibility,
                preferredEligibility = preferredEligibility,
                fee = fee,
                benefits = benefits,
                period = MomentRangeResponse.from(period),
                schedules = schedules.map { ResolvedScheduleResponse.from(it, state.records[it.id]) },
            )
        }
    }
}

// 해석된 일정 하나: 활동의 일정과 같은 칸에 내가 남긴 기록(record)을 더한다. 기록이 없으면(대기) null이다
data class ResolvedScheduleResponse(
    @get:JsonUnwrapped val schedule: ScheduleResponse,
    val record: StageRecordResponse?,
) {
    companion object {
        fun from(schedule: Schedule, record: RecordedStatus?) =
            ResolvedScheduleResponse(ScheduleResponse.from(schedule), record?.let(StageRecordResponse::from))
    }
}

// 단계에 사용자가 스스로 남긴 기록: 고른 상태 선택지와 그 종류·표시 이름(지금 값), 남긴 시각
data class StageRecordResponse(
    val statusOptionId: UUID,
    val kind: StatusKind,
    val label: String,
    val recordedAt: OffsetDateTime,
) {
    companion object {
        fun from(record: RecordedStatus) =
            StageRecordResponse(record.option.id, record.option.kind, record.option.label, record.recordedAt)
    }
}

// 내 활동 목록 응답. totalCount는 쪽과 관계없이 조건에 맞는 내 활동 수
data class MyActivityListResponse(val items: List<MyActivityResponse>, val totalCount: Int) {
    companion object {
        fun from(page: ParticipationPage) =
            MyActivityListResponse(page.participations.map(MyActivityResponse::from), page.totalCount)
    }
}

// 프로필의 활동 섹션: 참여 중과 지난 활동
data class ProfileActivitiesResponse(val participating: List<MyActivityResponse>, val past: List<MyActivityResponse>) {
    companion object {
        fun from(activities: ProfileActivities) = ProfileActivitiesResponse(
            activities.participating.map(MyActivityResponse::from),
            activities.past.map(MyActivityResponse::from),
        )
    }
}

// 선발 과정에서 내 자리(docs/api/participation.md "선발 과정 selection"). stages는 고른 구분으로 해석한 선발 일정을 단계로 묶은 것이고
// 단계마다 status가 붙는다(지원함이 아니면 null). currentStageId는 지금 단계의 id, awaitingResult는 지금 단계가 발표만 남았는지,
// next는 지금 단계에서 다음에 올 날짜(진행 일정이나 발표)다. 선발 일정이 없는 활동은 stages가 빈 목록이다
data class SelectionProgressResponse(
    val stages: List<StageProgressResponse>,
    val currentStageId: UUID?,
    val awaitingResult: Boolean,
    val next: StageDateResponse?,
) {
    companion object {
        fun from(selection: SelectionProgress) = SelectionProgressResponse(
            selection.stages.map { StageProgressResponse(SelectionStageResponse.from(it.stage), it.status) },
            selection.currentStageId,
            selection.awaitingResult,
            selection.next?.let(StageDateResponse::from),
        )
    }
}

// 단계 하나(활동 응답의 selectionStages 항목과 같은 칸)에 내 상태를 더한다
data class StageProgressResponse(@get:JsonUnwrapped val stage: SelectionStageResponse, val status: StageStatus?)

// kind: STEP(진행 일정) · ANNOUNCEMENT(발표). scheduleId는 그 일정, at은 그 일정의 시작이다
data class StageDateResponse(val kind: StageDateKind, val scheduleId: UUID, val at: MomentResponse) {
    companion object {
        fun from(date: StageDate) = StageDateResponse(date.kind, date.scheduleId, MomentResponse.from(date.at))
    }
}
