package io.wid.dearby.adaptor.web.v1.activities

import io.wid.dearby.application.activity.ActivityPage
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.StatusKind
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

// 활동 하나(조회·만들기·고치기 응답과 목록의 항목이 같은 모양이다). 프로그램은 id만 싣는다(종류·조직·커버·태그는
// GET /v1/programs/{id}). 모집 중 같은 상태와 D-day는 싣지 않는다(뒤 이슈). 날짜·시각은 한국 시각이다
data class ActivityResponse(
    val id: UUID,
    val programId: UUID,
    val name: String,
    val recruitment: MomentRangeResponse,
    val period: MomentRangeResponse,
    val place: Place?,
    val applyUrl: String?,
    val officialUrl: String?,
    val eligibility: List<String>,
    val fee: String?,
    val benefits: List<String>,
    val schedules: List<ScheduleResponse>,
) {
    companion object {
        fun from(activity: Activity) = with(activity) {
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
                fee = fee,
                benefits = benefits,
                schedules = schedules.map(ScheduleResponse::from),
            )
        }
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
) {
    companion object {
        fun from(schedule: Schedule) = with(schedule) {
            ScheduleResponse(
                id = id,
                phase = phase,
                title = title,
                from = from?.let(MomentResponse::from),
                to = to?.let(MomentResponse::from),
                dateLabel = dateLabel,
                statusOptions = statusOptions.map { StatusOptionResponse(it.id, it.kind, it.label) },
            )
        }
    }
}

// 상태 선택지 하나. id는 활동을 고쳐도 그대로다
data class StatusOptionResponse(val id: UUID, val kind: StatusKind, val label: String)

// 프로그램별 목록 응답. totalCount는 쪽과 관계없이 그 프로그램에 딸린 활동 수
data class ActivityListResponse(val items: List<ActivityResponse>, val totalCount: Int) {
    companion object {
        fun from(activityPage: ActivityPage) =
            ActivityListResponse(activityPage.activities.map(ActivityResponse::from), activityPage.totalCount)
    }
}
