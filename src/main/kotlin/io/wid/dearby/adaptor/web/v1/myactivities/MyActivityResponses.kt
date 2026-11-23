package io.wid.dearby.adaptor.web.v1.myactivities

import com.fasterxml.jackson.annotation.JsonUnwrapped
import io.wid.dearby.adaptor.web.v1.activities.ActivitySummaryResponse
import io.wid.dearby.adaptor.web.v1.activities.MomentRangeResponse
import io.wid.dearby.adaptor.web.v1.activities.MomentResponse
import io.wid.dearby.adaptor.web.v1.activities.ScheduleResponse
import io.wid.dearby.adaptor.web.v1.activities.SelectionStageResponse
import io.wid.dearby.application.participation.ActivityRecordView
import io.wid.dearby.application.participation.ParticipationPage
import io.wid.dearby.application.participation.ParticipationView
import io.wid.dearby.application.participation.PersonalRecordView
import io.wid.dearby.application.participation.ProfileActivities
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.StatusKind
import io.wid.dearby.domain.activity.linkVisibleSchedules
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
import io.wid.dearby.domain.pastactivity.PastActivityRequestStatus
import io.wid.dearby.domain.program.ProgramKind
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.util.UUID

// 내 활동 하나(docs/api/participation.md "내 활동"): 참가 기록과 지금 시각으로 계산한 상태, 고른 구분으로 해석한 값, 그 활동의 요약.
// status·selectionStatus·endReason·next·date는 저장한 값이 아니라 사용자가 남긴 기록과 날짜로 응답을 만들 때 정한 것이다.
// 모두 사용자가 스스로 남긴 기록이고 주최 측 확인이 아니다. trackIds는 지금 그 활동에 있는 고른 항목(묶음 순서)이다
// 수료: 표시한 시각과 누가 남겼는지(HOST 호스트 · SELF 본인 기록, 화면은 SELF에 "본인이 기록함"을 붙인다)
data class CompletionResponse(val completedAt: OffsetDateTime, val recordedBy: CompletionSource)

// 활동 기록 한 줄의 종류(지난 활동 추가): ACTIVITY(담은 활동) · PERSONAL(목록에 없는 지난 활동의 개인 기록, 본인이 기록함)
enum class RecordKind { ACTIVITY, PERSONAL }

// 개인 기록(활동에 이어지지 않은 지난 활동 등록 요청)의 값: 요청 id(고치기 · 지우기에 쓴다), 이름, 고른 조직(지금 이름, 없으면 null)과
// 조직 이름(자유 글이나 고를 때의 이름), 종류, 기간(yyyy-MM, 끝은 null일 수 있다), 링크, 수료 여부, 요청 상태(PENDING · REJECTED)와 반려 사유
data class PersonalRecordResponse(
    val id: UUID,
    val name: String,
    val organization: OrganizationRefResponse?,
    val organizationName: String,
    val kind: ProgramKind,
    val from: YearMonth,
    val to: YearMonth?,
    val url: String?,
    val completed: Boolean,
    val requestStatus: PastActivityRequestStatus,
    val reason: String?,
) {
    companion object {
        fun from(view: PersonalRecordView) = with(view.request) {
            PersonalRecordResponse(
                id, name, view.organization?.let { OrganizationRefResponse(it.id, it.name) }, organizationName, kind,
                from, to, url, completed, status, reason,
            )
        }
    }
}

data class OrganizationRefResponse(val id: UUID, val name: String)

data class MyActivityResponse(
    val activityId: UUID?, // 개인 기록(kind PERSONAL)이면 null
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
    val activity: ActivitySummaryResponse?, // 개인 기록이면 null
    val approvalStatus: ApprovalStatus?, // 앱 참여 신청의 상태(#117). 신청이 아닌 본인 기록이면 null
    val selection: SelectionProgressResponse, // 선발 단계와 단계마다 내 상태(진행 막대 · 날짜 목록)
    val completion: CompletionResponse?, // 수료(docs/api/participation.md "수료"). 참가자이고 수료로 표시됐을 때만
    val teamId: UUID? = null, // 팀으로 지원했으면 그 팀(docs/api/team.md "팀으로 지원하기")
    // 지난 활동 추가(docs/api/participation.md "지난 활동 추가")
    val kind: RecordKind = RecordKind.ACTIVITY,
    val selfRecorded: Boolean = false, // 본인 기록인지("본인이 기록함"): 앱 참여 신청이 아닌 기록과 개인 기록
    val attendedAt: OffsetDateTime? = null, // 수집한 활동에 "참여했어요"를 누른 때(본인 기록의 참가 확정). 없으면 null
    val confirmationRequest: Boolean = false, // 호스트가 연 활동에 "참여했어요"로 낸 참여 확인 요청(approvalStatus로 대기 · 확인 · 거절)
    val requestedCompletion: Boolean = false, // 참여 확인 요청에 "수료했어요"를 함께 골랐는지
    val personal: PersonalRecordResponse? = null, // 개인 기록의 값(kind PERSONAL일 때만)
) {
    companion object {
        // 활동 기록 한 줄(담은 활동이나 개인 기록)
        fun from(record: ActivityRecordView): MyActivityResponse = when (record) {
            is ParticipationView -> from(record)
            is PersonalRecordView -> personal(record)
        }

        // 개인 기록: 담은 활동과 같은 모양으로, 참가 확정(selectionStatus DONE)이고 기간만 있다
        private fun personal(view: PersonalRecordView) = MyActivityResponse(
            activityId = null,
            saveType = SaveType.APPLIED,
            trackIds = emptyList(),
            savedAt = view.request.createdAt,
            status = view.state.status,
            selectionStatus = SelectionStatus.DONE,
            endReason = view.state.endReason,
            currentStageId = null,
            next = view.state.next?.let(NextEventResponse::from),
            date = view.state.date,
            resolved = ResolvedResponse(
                place = null,
                eligibility = emptyList(),
                preferredEligibility = emptyList(),
                fee = null,
                benefits = emptyList(),
                period = MomentRangeResponse.from(view.state.period),
                schedules = emptyList(),
            ),
            activity = null,
            approvalStatus = null,
            selection = SelectionProgressResponse(emptyList(), null, false, null),
            completion = CompletionResponse(view.request.createdAt, CompletionSource.SELF)
                .takeIf { view.request.completed },
            kind = RecordKind.PERSONAL,
            selfRecorded = true,
            personal = PersonalRecordResponse.from(view),
        )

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
                resolved = ResolvedResponse.from(this, view.activity.activity),
                activity = ActivitySummaryResponse.from(view.activity),
                approvalStatus = view.participation.application?.status,
                selection = SelectionProgressResponse.from(selection),
                completion = view.participation.completion?.takeIf { participant }?.let {
                    CompletionResponse(it.completedAt, it.source)
                },
                teamId = view.participation.teamId,
                selfRecorded = view.participation.application == null,
                attendedAt = view.participation.attendedAt,
                confirmationRequest = view.participation.application?.confirmationRequest == true,
                requestedCompletion = view.participation.application?.requestedCompletion == true,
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

// 고른 구분으로 해석한 값(docs/api/activity.md "해석 규칙"을 서버가 계산한 것). 고르지 않았으면 활동의 기본값 그대로다.
// 일정의 접속 링크는 확정된 참가자이고 대상인 일정(선발이 남은 지원자는 선발 일정, "모두에게 공개"인 활동은 모두)에만 싣는다
// (docs/api/activity.md "접속 링크 공개")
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
        fun from(state: ParticipationState, activity: Activity) = with(state.resolved) {
            val visible = activity.linkVisibleSchedules(state.linkViewer(activity))
            ResolvedResponse(
                place = place,
                eligibility = eligibility,
                preferredEligibility = preferredEligibility,
                fee = fee,
                benefits = benefits,
                period = MomentRangeResponse.from(period),
                schedules = schedules.map { ResolvedScheduleResponse.from(it, it.id in visible, state.records[it.id]) },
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
        fun from(schedule: Schedule, linkVisible: Boolean, record: RecordedStatus?) = ResolvedScheduleResponse(
            ScheduleResponse.from(schedule, linkVisible),
            record?.let(StageRecordResponse::from),
        )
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
            MyActivityListResponse(page.participations.map { MyActivityResponse.from(it) }, page.totalCount)
    }
}

// 프로필의 활동 섹션: 참여 중과 지난 활동
data class ProfileActivitiesResponse(val participating: List<MyActivityResponse>, val past: List<MyActivityResponse>) {
    companion object {
        fun from(activities: ProfileActivities) = ProfileActivitiesResponse(
            activities.participating.map { MyActivityResponse.from(it) },
            activities.past.map { MyActivityResponse.from(it) },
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
