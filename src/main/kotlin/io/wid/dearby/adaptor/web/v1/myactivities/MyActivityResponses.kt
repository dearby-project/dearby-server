package io.wid.dearby.adaptor.web.v1.myactivities

import com.fasterxml.jackson.annotation.JsonUnwrapped
import io.wid.dearby.adaptor.web.v1.activities.ActivitySummaryResponse
import io.wid.dearby.adaptor.web.v1.activities.MomentRangeResponse
import io.wid.dearby.adaptor.web.v1.activities.MomentResponse
import io.wid.dearby.adaptor.web.v1.activities.ScheduleResponse
import io.wid.dearby.application.myactivity.MyActivityPage
import io.wid.dearby.application.myactivity.MyActivityView
import io.wid.dearby.application.myactivity.ProfileActivities
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.StatusKind
import io.wid.dearby.domain.myactivity.EndReason
import io.wid.dearby.domain.myactivity.MyActivityState
import io.wid.dearby.domain.myactivity.MyActivityStatus
import io.wid.dearby.domain.myactivity.NextEvent
import io.wid.dearby.domain.myactivity.NextEventType
import io.wid.dearby.domain.myactivity.RecordedStatus
import io.wid.dearby.domain.myactivity.SaveType
import io.wid.dearby.domain.myactivity.SelectionStatus
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

// 내 활동 하나(docs/api/my-activity.md "내 활동"): 담은 기록과 지금 시각으로 계산한 상태, 고른 구분으로 해석한 값, 그 활동의 요약.
// status·selectionStatus·endReason·next·date는 저장한 값이 아니라 사용자가 남긴 기록과 날짜로 응답을 만들 때 정한 것이다.
// 모두 사용자가 스스로 남긴 기록이고 주최 측 확인이 아니다. trackIds는 지금 그 활동에 있는 고른 항목(묶음 순서)이다
data class MyActivityResponse(
    val activityId: UUID,
    val saveType: SaveType,
    val trackIds: List<UUID>,
    val savedAt: OffsetDateTime,
    val status: MyActivityStatus?,
    val selectionStatus: SelectionStatus?,
    val endReason: EndReason?,
    val currentStageId: UUID?,
    val next: NextEventResponse?,
    val date: LocalDate,
    val resolved: ResolvedResponse,
    val activity: ActivitySummaryResponse,
) {
    companion object {
        fun from(view: MyActivityView) = with(view.state) {
            MyActivityResponse(
                activityId = view.myActivity.activityId,
                saveType = view.myActivity.saveType,
                trackIds = resolved.tracks.map { it.id },
                savedAt = view.myActivity.savedAt,
                status = status,
                selectionStatus = selectionStatus,
                endReason = endReason,
                currentStageId = currentStageId,
                next = next?.let(NextEventResponse::from),
                date = date,
                resolved = ResolvedResponse.from(this),
                activity = ActivitySummaryResponse.from(view.activity),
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
    val fee: String?,
    val benefits: List<String>,
    val period: MomentRangeResponse,
    val schedules: List<ResolvedScheduleResponse>,
) {
    companion object {
        fun from(state: MyActivityState) = with(state.resolved) {
            ResolvedResponse(
                place = place,
                eligibility = eligibility,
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
        fun from(page: MyActivityPage) =
            MyActivityListResponse(page.myActivities.map(MyActivityResponse::from), page.totalCount)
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
