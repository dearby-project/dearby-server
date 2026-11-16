package io.wid.dearby.adaptor.web.v1.myactivities

import io.wid.dearby.application.participation.AnnouncementPreview
import io.wid.dearby.application.participation.AnnouncementSummary
import io.wid.dearby.application.participation.Mark
import io.wid.dearby.application.participation.SelectionService
import io.wid.dearby.application.participation.SelectionSettings
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.participation.ResultNotice
import io.wid.dearby.domain.participation.StageOutcome
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 선발 결과 발표(docs/api/participation.md "선발 결과 발표"): 결과를 알리는 방식, 단계마다의 표시와 발표. 모두 로그인 필요, 호스트 권한으로 판정한다
@RestController
@RequestMapping("/v1/activities/{activityId}")
@RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
class SelectionController(private val selectionService: SelectionService) {

    @GetMapping("/selection")
    fun get(@PathVariable activityId: UUID, user: User) =
        SelectionResponse.from(selectionService.settings(user, activityId))

    // 결과를 알리는 방식 바꾸기(activity.edit)
    @PutMapping("/selection")
    fun set(@PathVariable activityId: UUID, @RequestBody request: SelectionRequest, user: User) =
        SelectionResponse.from(selectionService.setResultNotice(user, activityId, request.resultNotice))

    // 그 단계의 지원자들에게 합격 · 불합격 표시(participant.decide). 200과 바뀐 신청자들
    @PutMapping("/selection-marks")
    fun mark(
        @PathVariable activityId: UUID,
        @Valid @RequestBody request: MarksRequest,
        user: User,
    ): ApplicantListResponse {
        val items = selectionService.mark(
            user,
            activityId,
            request.stageId,
            request.marks.map {
                Mark(it.userId, it.outcome)
            },
        )
            .map(ApplicantResponse::from)
        return ApplicantListResponse(items, items.size)
    }

    // 그 단계의 표시를 한꺼번에 발표(participant.decide). trackIds가 있으면 그 대상의 지원자만
    @PostMapping("/selection-announcements")
    fun announce(
        @PathVariable activityId: UUID,
        @Valid @RequestBody request: AnnouncementRequest,
        user: User,
    ): AnnouncementSummary = selectionService.announce(user, activityId, request.stageId, request.trackIds)

    // 발표 미리 보기(participant.view · participant.decide). 발표와 같은 규칙으로 세기만 하고 바꾸지 않는다
    @GetMapping("/selection-announcement-preview")
    fun preview(
        @PathVariable activityId: UUID,
        @RequestParam("stageId", required = false) stageId: UUID?,
        @RequestParam("trackIds", required = false) trackIds: List<UUID>?,
        user: User,
    ): AnnouncementPreview {
        val tracks = trackIds.orEmpty()
        if (tracks.size > MAX_TRACK_IDS) throw InvalidInputException("요청 값이 올바르지 않습니다: trackIds")
        return selectionService.preview(user, activityId, stageId, tracks)
    }

    private companion object {
        const val MAX_TRACK_IDS = 15
    }
}

data class SelectionRequest(val resultNotice: ResultNotice)

data class SelectionResponse(val resultNotice: ResultNotice, val stages: List<Stage>) {
    data class Stage(val id: UUID, val name: String)

    companion object {
        fun from(settings: SelectionSettings) =
            SelectionResponse(settings.resultNotice, settings.stages.map { Stage(it.id, it.name) })
    }
}

// stageId는 단계를 적지 않은 활동이면 빼거나 null. outcome이 null이면 표시를 지운다
data class MarksRequest(val stageId: UUID? = null, @field:Size(min = 1, max = 1000) val marks: List<MarkRequest>)

data class MarkRequest(val userId: UUID, val outcome: StageOutcome? = null)

data class AnnouncementRequest(val stageId: UUID? = null, @field:Size(max = 15) val trackIds: List<UUID> = emptyList())
