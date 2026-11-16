package io.wid.dearby.adaptor.web.v1.applicationforms

import io.wid.dearby.adaptor.web.v1.myactivities.AnswerResponse
import io.wid.dearby.application.applicationform.ApplicationFormService
import io.wid.dearby.application.applicationform.FormResult
import io.wid.dearby.application.applicationform.QuestionDraft
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.domain.applicationform.ApplicationForm
import io.wid.dearby.domain.applicationform.Question
import io.wid.dearby.domain.applicationform.QuestionKind
import io.wid.dearby.domain.participation.ApprovalStatus
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.UUID

// 지원서 질문과 내 신청(docs/api/participation.md "지원서 질문과 답변"). 질문 보기는 토큰 없이(활동을 볼 수 있으면),
// 질문 고치기는 운영자나 그 활동의 activity.edit, 내 신청은 토큰의 사용자 자신의 것이다
@RestController
@RequestMapping("/v1")
class ApplicationFormController(
    private val applicationFormService: ApplicationFormService,
    private val participationService: ParticipationService,
) {

    @PermitAll
    @GetMapping("/activities/{activityId}/questions")
    fun get(@PathVariable activityId: UUID, user: User?) =
        QuestionsResponse.from(applicationFormService.get(activityId, user))

    // 질문 목록을 통째로 바꾼다. 신청이 있으면 지금 질문은 그대로 두고 새 질문만 더할 수 있다(409 QUESTIONS_LOCKED)
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/activities/{activityId}/questions")
    fun replace(@PathVariable activityId: UUID, @Valid @RequestBody request: QuestionsRequest, user: User) =
        QuestionsResponse.from(applicationFormService.replace(user, activityId, request.questions.map { it.toDraft() }))

    // 내 신청과 낸 답. 신청이 없으면 404 APPLICATION_NOT_FOUND
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @GetMapping("/my-applications/{activityId}")
    fun mine(@PathVariable activityId: UUID, user: User): MyApplicationResponse {
        val detail = participationService.myApplication(user.id, activityId)
        val application = checkNotNull(detail.participation.application)
        return MyApplicationResponse(
            activityId = activityId,
            approvalStatus = application.status,
            appliedAt = application.appliedAt,
            decidedAt = application.decidedAt,
            trackIds = detail.participation.trackIds,
            answers = AnswerResponse.of(detail),
        )
    }
}

data class QuestionsRequest(
    @field:Size(max = ApplicationForm.MAX_QUESTION_COUNT) @field:Valid val questions: List<QuestionRequest>,
)

data class QuestionRequest(
    val id: UUID? = null,
    val kind: QuestionKind,
    @field:Size(max = Question.TITLE_MAX_LENGTH) val title: String,
    @field:Size(max = Question.DESCRIPTION_MAX_LENGTH) val description: String? = null,
    val required: Boolean = false,
    @field:Size(max = Question.MAX_OPTION_COUNT) val options: List<String> = emptyList(),
) {
    fun toDraft() = QuestionDraft(id, kind, title, description, required, options)
}

// locked: 신청이 있어 지금 질문은 고치거나 지울 수 없다(더하기만 된다)
data class QuestionsResponse(val questions: List<QuestionResponse>, val locked: Boolean) {
    companion object {
        fun from(result: FormResult) = QuestionsResponse(
            result.form.questions.map {
                QuestionResponse(it.id, it.kind, it.title, it.description, it.required, it.options)
            },
            result.locked,
        )
    }
}

data class QuestionResponse(
    val id: UUID,
    val kind: QuestionKind,
    val title: String,
    val description: String?,
    val required: Boolean,
    val options: List<String>,
)

data class MyApplicationResponse(
    val activityId: UUID,
    val approvalStatus: ApprovalStatus,
    val appliedAt: OffsetDateTime,
    val decidedAt: OffsetDateTime?,
    val trackIds: List<UUID>,
    val answers: List<AnswerResponse>,
)
