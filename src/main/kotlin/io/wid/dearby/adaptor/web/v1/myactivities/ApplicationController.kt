package io.wid.dearby.adaptor.web.v1.myactivities

import io.wid.dearby.application.participation.ApplicantDetail
import io.wid.dearby.application.participation.ApplicantView
import io.wid.dearby.application.participation.ApplicationDetail
import io.wid.dearby.application.participation.AttendanceService
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.participation.SelectionService
import io.wid.dearby.application.participation.TrackCount
import io.wid.dearby.application.team.TeamService
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.applicationform.AnswerDraft
import io.wid.dearby.domain.applicationform.ApplicationForm
import io.wid.dearby.domain.applicationform.Question
import io.wid.dearby.domain.applicationform.QuestionKind
import io.wid.dearby.domain.participation.ApprovalStatus
import io.wid.dearby.domain.participation.SelectionPosition
import io.wid.dearby.domain.participation.StageOutcome
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.UUID

// 앱 참여 신청 · 신청자 목록 · 승인 거절(docs/api/participation.md "앱 참여 신청", #117). 모두 로그인 필요.
// 신청은 토큰의 사용자 자신의 것이고, 목록 · 결정은 그 활동의 participant.view · participant.decide로 판정한다(운영자는 전부)
@RestController
@RequestMapping("/v1/activities/{activityId}")
@RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
class ApplicationController(
    private val participationService: ParticipationService,
    private val selectionService: SelectionService,
    private val teamService: TeamService,
    private val attendanceService: AttendanceService,
) {

    // 200과 내 활동. 이미 대기 · 승인이면 고른 구분만 바꾼다
    @PostMapping("/applications")
    fun apply(
        @PathVariable activityId: UUID,
        @Valid @RequestBody(required = false) request: ApplicationRequest?,
        user: User,
    ): MyActivityResponse {
        // 개인 지원은 팀을 받지 않는 활동이거나 팀에 들지 않은 사람만(docs/api/team.md "팀으로 지원하기")
        teamService.requireIndividualApplication(user, activityId)
        return MyActivityResponse.from(
            participationService.apply(
                user,
                activityId,
                request?.trackIds.orEmpty(),
                request?.answers?.map { it.toDraft() },
            ),
        )
    }

    // 신청자 전부(신청 순, 쪽 없음: 정원이 10000까지라 한 번에 준다). 확인을 기다리는 참여 확인 요청(지난 활동 추가)은 선발 · 승인 대기와
    // 섞지 않게 기본으로 빼고, includeConfirmationRequests=true면 넣는다(줄의 confirmationRequest로 가른다)
    @GetMapping("/participants")
    fun participants(
        @PathVariable activityId: UUID,
        @RequestParam("includeConfirmationRequests", defaultValue = "false") includeConfirmationRequests: Boolean,
        user: User,
    ): ApplicantListResponse {
        val items = participationService.applicants(user, activityId, includeConfirmationRequests)
            .map(ApplicantResponse::from)
        return ApplicantListResponse(items, items.size, participationService.trackCounts(activityId))
    }

    // 신청자 한 사람과 고른 구분 · 지원서 답(docs/api/participation.md "지원서 질문과 답변"). 운영자나 participant.view · participant.decide
    @GetMapping("/participants/{userId}")
    fun participant(@PathVariable activityId: UUID, @PathVariable userId: UUID, user: User) =
        ApplicantDetailResponse.from(participationService.applicant(user, activityId, userId))

    // 수료 표시 · 지우기(docs/api/participation.md "수료"). 운영자나 participant.decide. 200과 그 신청자
    @PutMapping("/participants/{userId}/completion")
    fun complete(@PathVariable activityId: UUID, @PathVariable userId: UUID, user: User) =
        ApplicantResponse.from(participationService.setCompleted(user, activityId, listOf(userId), true).single())

    @DeleteMapping("/participants/{userId}/completion")
    fun uncomplete(@PathVariable activityId: UUID, @PathVariable userId: UUID, user: User) =
        ApplicantResponse.from(participationService.setCompleted(user, activityId, listOf(userId), false).single())

    // 한꺼번에 수료 표시. userIds를 빼거나 비우면 확정된 참가자 전원. 200과 바꾼 신청자들
    @PostMapping("/completions")
    fun completeAll(
        @PathVariable activityId: UUID,
        @Valid @RequestBody(required = false) request: CompletionsRequest?,
        user: User,
    ): ApplicantListResponse {
        val items = participationService.setCompleted(user, activityId, request?.userIds.orEmpty(), true)
            .map(ApplicantResponse::from)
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
        return ApplicantResponse.from(selectionService.decide(user, activityId, userId, request.status))
    }

    // 참여 확인 요청(지난 활동 추가, docs/api/participation.md "지난 활동 추가"): "참여했어요"로 들어온 요청을 신청 순으로.
    // status(PENDING · APPROVED · REJECTED, 빼면 PENDING)로 거른다. 운영자나 participant.view
    @GetMapping("/confirmation-requests")
    fun confirmationRequests(
        @PathVariable activityId: UUID,
        @RequestParam("status", required = false) status: ApprovalStatus?,
        user: User,
    ): ApplicantListResponse {
        val items = participationService.confirmationRequests(user, activityId, status).map(ApplicantResponse::from)
        return ApplicantListResponse(items, items.size)
    }

    // 참여 확인 요청 확인(APPROVED) · 거절(REJECTED). completed를 빼면 요청한 수료 여부대로. 운영자나 participant.decide. 200과 그 신청자
    @PutMapping("/confirmation-requests/{userId}")
    fun decideConfirmation(
        @PathVariable activityId: UUID,
        @PathVariable userId: UUID,
        @RequestBody request: ConfirmationDecisionRequest,
        user: User,
    ): ApplicantResponse {
        if (request.status == ApprovalStatus.PENDING) throw InvalidInputException("요청 값이 올바르지 않습니다: status")
        return ApplicantResponse.from(
            attendanceService.decideConfirmation(user, activityId, userId, request.status, request.completed),
        )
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

// answers는 지원서 질문의 답(docs/api/participation.md "지원서 질문과 답변"). 빼면 저장된 답을 그대로 둔다
data class ApplicationRequest(
    @field:Size(max = 5) val trackIds: List<UUID> = emptyList(),
    @field:Size(max = ApplicationForm.MAX_QUESTION_COUNT) @field:Valid val answers: List<AnswerRequest>? = null,
)

// 답 하나: 글 질문(짧은 글 · 긴 글 · 링크)은 text, 고르는 질문은 choices(선택지 글 그대로)
data class AnswerRequest(
    val questionId: UUID,
    val text: String? = null,
    @field:Size(max = Question.MAX_OPTION_COUNT) val choices: List<String> = emptyList(),
) {
    fun toDraft() = AnswerDraft(questionId, text, choices)
}

data class ApprovalRequest(val status: ApprovalStatus)

// 참여 확인 요청의 결정. completed는 확인할 때 수료로 표시할지(빼면 요청한 대로)
data class ConfirmationDecisionRequest(val status: ApprovalStatus, val completed: Boolean? = null)

data class CompletionsRequest(@field:Size(max = 10000) val userIds: List<UUID> = emptyList())

// 신청자: 기본 프로필(프로필이 없으면 handle · name · imageUrl이 null)과 신청 상태 · 시각, 지금 구분 항목(trackIds),
// 선발 자리(selection, docs/api/participation.md "선발 결과 발표")
data class ApplicantResponse(
    val userId: UUID,
    val handle: String?,
    val name: String?,
    val imageUrl: String?,
    val approvalStatus: ApprovalStatus,
    val appliedAt: OffsetDateTime,
    val decidedAt: OffsetDateTime?,
    val trackIds: List<UUID>,
    val selection: ApplicantSelectionResponse?,
    val completedAt: OffsetDateTime?, // 호스트가 수료로 표시한 시각(docs/api/participation.md "수료"). 없으면 null
    val teamId: UUID?, // 팀으로 지원했으면 그 팀(docs/api/team.md "팀으로 지원하기"). 지원자 목록은 이것으로 팀을 한 줄로 묶는다
    // 지금 든 팀(지원한 팀 · 활동 안에서 꾸린 팀 · 호스트가 나눈 팀, 없으면 null). 활동 안의 팀으로 묶어 볼 때 쓴다(docs/api/team.md "신청자 목록의 팀")
    val currentTeamId: UUID?,
    // 지난 활동 추가: "참여했어요"로 들어온 참여 확인 요청인지와 요청한 수료 여부(docs/api/participation.md "지난 활동 추가")
    val confirmationRequest: Boolean = false,
    val requestedCompletion: Boolean = false,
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
                view.trackIds,
                view.position?.let(ApplicantSelectionResponse::from),
                view.completion?.completedAt,
                view.teamId,
                currentTeamId,
                application.confirmationRequest,
                application.requestedCompletion,
            )
        }
    }
}

// 선발 자리: 지금 단계(대기일 때. 단계를 적지 않은 활동은 id · name이 null), 거기에 해 둔 발표 전 표시, 불합격한 단계(거절됐고 단계 결과로 끝났을 때),
// 지금 단계가 그 사람의 마지막 단계인지(합격을 발표하면 확정. 대기가 아니면 null)와 다음 단계(마지막이면 null). 트랙마다 건너뛰는 단계가 달라 사람마다 다르다
data class ApplicantSelectionResponse(
    val currentStage: StageRef?,
    val mark: StageOutcome?,
    val failedStage: StageRef?,
    val lastStage: Boolean?,
    val nextStage: StageRef?,
) {
    data class StageRef(val id: UUID?, val name: String?)

    companion object {
        fun from(position: SelectionPosition) = ApplicantSelectionResponse(
            position.current?.let { StageRef(it.stageId, it.name) },
            position.mark?.outcome,
            position.failed?.let { StageRef(it.stageId, it.name) },
            position.current?.let { position.last },
            position.nextStage?.let { StageRef(it.stageId, it.name) },
        )
    }
}

// trackCounts는 골라 담기가 아닌 구분의 항목마다 지금 확정된 수 · 정원(신청자 목록에만, 다른 응답은 빈 목록)
data class ApplicantListResponse(
    val items: List<ApplicantResponse>,
    val totalCount: Int,
    val trackCounts: List<TrackCount> = emptyList(),
)

// 신청자 한 사람: 목록의 칸에 고른 구분과 지원서 답을 더한 것
data class ApplicantDetailResponse(
    val selection: ApplicantSelectionResponse?,
    val userId: UUID,
    val handle: String?,
    val name: String?,
    val imageUrl: String?,
    val approvalStatus: ApprovalStatus,
    val appliedAt: OffsetDateTime,
    val decidedAt: OffsetDateTime?,
    val trackIds: List<UUID>,
    val answers: List<AnswerResponse>,
    val teamId: UUID?, // 목록 한 줄과 같다
    val currentTeamId: UUID?,
    val confirmationRequest: Boolean = false,
    val requestedCompletion: Boolean = false,
) {
    companion object {
        fun from(detail: ApplicantDetail): ApplicantDetailResponse {
            val row = ApplicantResponse.from(detail.applicant)
            return ApplicantDetailResponse(
                row.selection,
                row.userId,
                row.handle,
                row.name,
                row.imageUrl,
                row.approvalStatus,
                row.appliedAt,
                row.decidedAt,
                detail.application.participation.trackIds,
                AnswerResponse.of(detail.application),
                row.teamId,
                row.currentTeamId,
                row.confirmationRequest,
                row.requestedCompletion,
            )
        }
    }
}

// 답 하나와 그 질문(지금의 제목 · 종류). 답하지 않은 질문은 싣지 않는다
data class AnswerResponse(
    val questionId: UUID,
    val kind: QuestionKind,
    val title: String,
    val text: String?,
    val choices: List<String>,
) {
    companion object {
        fun of(detail: ApplicationDetail): List<AnswerResponse> {
            val questions = detail.form.questions.associateBy { it.id }
            return detail.answers.mapNotNull { answer ->
                questions[answer.questionId]?.let {
                    AnswerResponse(answer.questionId, it.kind, it.title, answer.text, answer.choices)
                }
            }
        }
    }
}
