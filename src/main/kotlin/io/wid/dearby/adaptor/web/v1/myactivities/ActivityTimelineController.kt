package io.wid.dearby.adaptor.web.v1.myactivities

import com.fasterxml.jackson.annotation.JsonUnwrapped
import io.wid.dearby.adaptor.web.v1.activities.MomentRangeResponse
import io.wid.dearby.adaptor.web.v1.activities.ScheduleResponse
import io.wid.dearby.adaptor.web.v1.activities.SelectionStageResponse
import io.wid.dearby.application.participation.ActivityTimeline
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.domain.activity.LinkViewer
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.Track
import io.wid.dearby.domain.activity.TrackGroup
import io.wid.dearby.domain.activity.TrackGroupIcon
import io.wid.dearby.domain.activity.TrackGroupLabel
import io.wid.dearby.domain.activity.TrackMode
import io.wid.dearby.domain.activity.linkVisibleSchedules
import io.wid.dearby.domain.participation.StageStatus
import io.wid.dearby.domain.user.User
import jakarta.annotation.security.PermitAll
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 활동의 타임라인(docs/api/participation.md "활동의 타임라인"): 활동 상세의 선발 과정 카드와 일정 카드의 재료. 토큰 없이 부르고
// (@PermitAll) 토큰이 있으면 내 구분과 진행 상태가 붙는다. 활동 주소 아래에 두지만 내 참가 기록을 읽으므로 participation 쪽이 받는다
@RestController
@RequestMapping("/v1/activities/{activityId}")
class ActivityTimelineController(private val participationService: ParticipationService) {

    // trackIds: 고른 구분 항목(쉼표로 여러 개, 묶음마다 하나). 빼면 내 참가 기록의 구분(없으면 고르지 않은 것). 빈 값(trackIds=)은
    // 아무것도 고르지 않은 것이다. 이 활동에 없는 id는 무시한다. UUID가 아니면 400, 없는 활동 404
    @PermitAll
    @GetMapping("/timeline")
    fun timeline(
        @PathVariable activityId: UUID,
        @RequestParam("trackIds", required = false) trackIds: List<UUID>?,
        user: User?,
    ): ActivityTimelineResponse {
        val timeline = participationService.timeline(activityId, trackIds, user)
        // 접속 링크는 내 구분 기준으로 볼 수 있는 것만(trackIds로 고른 구분과 상관없다, docs/api/activity.md "접속 링크 공개")
        return ActivityTimelineResponse.from(
            timeline,
            participationService.linkViewer(user, timeline.activity.activity),
        )
    }
}

data class ActivityTimelineResponse(
    val activityId: UUID,
    val trackChoice: TrackChoiceResponse,
    val datesHidden: Boolean,
    val selection: TimelineSelectionResponse,
    val period: MomentRangeResponse?,
    val schedules: List<ScheduleResponse>,
) {
    companion object {
        fun from(timeline: ActivityTimeline, links: LinkViewer) = with(timeline) {
            val visible = activity.activity.linkVisibleSchedules(links)
            val statuses = progress?.stages?.associate { it.stage.id to it.status }
            ActivityTimelineResponse(
                activityId = activity.activity.id,
                trackChoice = TrackChoiceResponse(
                    required = choiceGroups.isNotEmpty(),
                    groups = choiceGroups.map(TrackChoiceGroupResponse::from),
                    trackIds = chosen.map { it.id },
                    myTrackIds = mine?.map { it.id },
                    mine = isMine,
                ),
                datesHidden = datesHidden,
                selection = TimelineSelectionResponse(
                    stages = stages.map {
                        TimelineStageResponse(SelectionStageResponse.from(it, datesHidden), statuses?.get(it.id))
                    },
                    currentStageId = progress?.currentStageId,
                    awaitingResult = progress?.awaitingResult ?: false,
                    next = progress?.next?.takeUnless { datesHidden }?.let(StageDateResponse::from),
                ),
                period = MomentRangeResponse.from(resolved.period).takeUnless { datesHidden },
                schedules = resolved.schedules
                    .filter { it.phase == SchedulePhase.ACTIVITY && !datesHidden }
                    .map { ScheduleResponse.from(it, it.id in visible) },
            )
        }
    }
}

// required: 일정이 구분에 따라 갈리는지(groups가 비어 있지 않다). groups: 골라야 하는 구분과 그 항목(일정을 적은 구분만).
// trackIds: 이번 응답을 계산한 항목(묶음 순서). myTrackIds: 내 참가 기록의 구분(담지 않았거나 토큰이 없으면 null).
// mine: 이번 응답이 내 구분으로 계산한 것인지(내 진행 상태는 이때만 붙는다)
data class TrackChoiceResponse(
    val required: Boolean,
    val groups: List<TrackChoiceGroupResponse>,
    val trackIds: List<UUID>,
    val myTrackIds: List<UUID>?,
    val mine: Boolean,
)

data class TrackChoiceGroupResponse(
    val id: UUID,
    val label: TrackGroupLabel,
    val name: String,
    val icon: TrackGroupIcon?,
    val mode: TrackMode, // 늘 APPLY(지원할 때 고름)다: 골라 담기 · 호스트가 배정하는 구분은 고르게 하지 않는다
    val tracks: List<TrackChoiceTrackResponse>,
) {
    companion object {
        fun from(group: TrackGroup) = TrackChoiceGroupResponse(
            group.id,
            group.label,
            group.name,
            group.icon,
            group.mode,
            group.tracks.map(::track),
        )

        private fun track(track: Track) = TrackChoiceTrackResponse(track.id, track.name)
    }
}

data class TrackChoiceTrackResponse(val id: UUID, val name: String)

// 선발 과정: 단계와(내 구분으로 계산했고 지원함이면) 단계마다 내 상태. 내 상태가 없으면 status는 null,
// currentStageId · next는 null, awaitingResult는 false다
data class TimelineSelectionResponse(
    val stages: List<TimelineStageResponse>,
    val currentStageId: UUID?,
    val awaitingResult: Boolean,
    val next: StageDateResponse?,
)

data class TimelineStageResponse(@get:JsonUnwrapped val stage: SelectionStageResponse, val status: StageStatus?)
