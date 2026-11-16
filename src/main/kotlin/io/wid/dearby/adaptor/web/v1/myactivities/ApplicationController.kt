package io.wid.dearby.adaptor.web.v1.myactivities

import io.wid.dearby.application.participation.ApplicantView
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.participation.ApprovalStatus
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
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.UUID

// 앱 참여 신청 · 신청자 목록 · 승인 거절(docs/api/participation.md "앱 참여 신청", #117). 모두 로그인 필요.
// 신청은 토큰의 사용자 자신의 것이고, 목록 · 결정은 그 활동의 participant.view · participant.decide로 판정한다(운영자는 전부)
@RestController
@RequestMapping("/v1/activities/{activityId}")
@RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
class ApplicationController(private val participationService: ParticipationService) {

    // 200과 내 활동. 이미 대기 · 승인이면 고른 구분만 바꾼다
    @PostMapping("/applications")
    fun apply(
        @PathVariable activityId: UUID,
        @Valid @RequestBody(required = false) request: ApplicationRequest?,
        user: User,
    ) = MyActivityResponse.from(participationService.apply(user, activityId, request?.trackIds.orEmpty()))

    // 신청자 전부(신청 순, 쪽 없음: 정원이 10000까지라 한 번에 준다)
    @GetMapping("/participants")
    fun participants(@PathVariable activityId: UUID, user: User): ApplicantListResponse {
        val items = participationService.applicants(user, activityId).map(ApplicantResponse::from)
        return ApplicantListResponse(items, items.size)
    }

    // 승인(APPROVED) · 거절(REJECTED). 200과 그 신청자
    @PutMapping("/participants/{userId}/approval")
    fun decide(
        @PathVariable activityId: UUID,
        @PathVariable userId: UUID,
        @RequestBody request: ApprovalRequest,
        user: User,
    ): ApplicantResponse {
        if (request.status == ApprovalStatus.PENDING) throw InvalidInputException("요청 값이 올바르지 않습니다: status")
        return ApplicantResponse.from(participationService.decide(user, activityId, userId, request.status))
    }

    // 호스트가 참가자의 구분 항목을 정한다(호스트가 배정하는 구분, 지원할 때 고른 항목 바꾸기). 운영자나 participant.decide.
    // 200과 정한 뒤의 항목. 신청이 없으면 404 APPLICATION_NOT_FOUND, 골라 담기 구분의 항목이면 400
    @PutMapping("/participants/{userId}/tracks")
    fun assignTracks(
        @PathVariable activityId: UUID,
        @PathVariable userId: UUID,
        @Valid @RequestBody request: TrackAssignmentRequest,
        user: User,
    ) = TrackAssignmentResponse(userId, participationService.assignTracks(user, activityId, userId, request.trackIds))
}

// trackIds는 묶음마다 하나까지 고른 구분 항목(내 활동 담기와 같다). 본문을 빼도 된다
// 호스트가 정하는 그 참가자의 구분 항목(묶음마다 하나까지). 넣지 않은 구분은 비운다
data class TrackAssignmentRequest(@field:Size(max = 5) val trackIds: List<UUID> = emptyList())

data class TrackAssignmentResponse(val userId: UUID, val trackIds: List<UUID>)

data class ApplicationRequest(@field:Size(max = 5) val trackIds: List<UUID> = emptyList())

data class ApprovalRequest(val status: ApprovalStatus)

// 신청자: 기본 프로필(프로필이 없으면 handle · name · imageUrl이 null)과 신청 상태 · 시각
data class ApplicantResponse(
    val userId: UUID,
    val handle: String?,
    val name: String?,
    val imageUrl: String?,
    val approvalStatus: ApprovalStatus,
    val appliedAt: OffsetDateTime,
    val decidedAt: OffsetDateTime?,
) {
    companion object {
        fun from(view: ApplicantView) = with(view.applicant) {
            ApplicantResponse(
                userId,
                handle,
                name,
                view.imageUrl,
                application.status,
                application.appliedAt,
                application.decidedAt,
            )
        }
    }
}

data class ApplicantListResponse(val items: List<ApplicantResponse>, val totalCount: Int)
