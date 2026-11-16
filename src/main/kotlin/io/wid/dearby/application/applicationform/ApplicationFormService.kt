package io.wid.dearby.application.applicationform

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.applicationform.required.ApplicationFormRepository
import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.JoinMode
import io.wid.dearby.domain.applicationform.Answer
import io.wid.dearby.domain.applicationform.ApplicationForm
import io.wid.dearby.domain.applicationform.Question
import io.wid.dearby.domain.applicationform.QuestionId
import io.wid.dearby.domain.applicationform.QuestionKind
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 지원서 질문(docs/api/participation.md "지원서 질문과 답변"). activity(활동 읽기 · 잠금)와 authority(호스트 판정)를 한 방향으로 부른다.
// 신청할 때의 답 검사와 저장은 participation이 이 서비스를 불러서 한다(participation → applicationform 한 방향)
@Service
class ApplicationFormService(
    private val applicationFormRepository: ApplicationFormRepository,
    private val activityService: ActivityService,
    private val authorityService: AuthorityService,
) {

    /**
     * 그 활동의 질문 목록과 고칠 수 없게 됐는지(신청이 있음). 활동을 볼 수 있는 사람은 누구나 본다(지원서를 그린다).
     * @throws NotFoundException 없는 활동이거나 그 프로그램이 viewer에게 열리지 않을 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun get(activityId: ActivityId, viewer: User?): FormResult {
        activityService.get(activityId, viewer)
        return FormResult(
            applicationFormRepository.find(activityId),
            applicationFormRepository.hasApplications(activityId),
        )
    }

    /**
     * 질문 목록을 통째로 바꾼다. 운영자이거나 그 활동에서 activity.edit이 있어야 한다. 앱에서 신청받는 활동(INSTANT · APPROVAL)에만 둔다.
     * 신청이 하나라도 있으면 지금 질문은 그대로 두고(순서만 바꿀 수 있다) 새 질문만 더할 수 있다.
     * 활동 행을 신청 · 결정과 같은 잠금으로 잡으므로 신청과 차례가 정해진다(검사한 뒤 신청이 끼어들지 않는다).
     * @throws NotFoundException 없는 활동일 때
     * @throws ForbiddenException activity.edit이 없을 때
     * @throws ConflictException 앱 참여 활동이 아닐 때(NOT_APP_JOIN), 신청이 있는데 지금 질문을 고치거나 지웠을 때(QUESTIONS_LOCKED)
     * @throws InvalidInputException 값이 규칙에 맞지 않을 때, 이 활동에 없는 질문 id
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class, InvalidInputException::class)
    @Transactional
    fun replace(user: User, activityId: ActivityId, drafts: List<QuestionDraft>): FormResult {
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(activityId))
        val activity = activityService.lockForJoining(activityId)
        if (activity.joining.mode == JoinMode.EXTERNAL) {
            throw ConflictException(
                "앱에서 신청받는 활동에만 지원서 질문을 둡니다",
                "Questions on external activity: $activityId",
                "NOT_APP_JOIN",
            )
        }
        val current = applicationFormRepository.find(activityId)
        val known = current.questions.map { it.id }.toSet()
        val questions = drafts.mapIndexed { index, draft ->
            if (draft.id != null && draft.id !in known) {
                throw InvalidInputException("요청 값이 올바르지 않습니다: questions[$index].id")
            }
            Question.create(
                draft.id ?: UUID.randomUUID(),
                draft.kind,
                draft.title,
                draft.description,
                draft.required,
                draft.options,
            )
        }
        val locked = applicationFormRepository.hasApplications(activityId)
        val replaced = current.replace(questions, locked)
        applicationFormRepository.save(replaced, now())
        return FormResult(replaced, locked)
    }

    // 그 활동의 질문 목록(신청이 답을 검사할 때). 활동 행은 부르는 쪽이 이미 잠갔다
    @Transactional(readOnly = true)
    fun form(activityId: ActivityId): ApplicationForm = applicationFormRepository.find(activityId)

    // 그 신청의 답(질문 순서)
    @Transactional(readOnly = true)
    fun answers(activityId: ActivityId, userId: UserId): List<Answer> =
        applicationFormRepository.findAnswers(activityId, userId)

    // 그 신청의 답을 통째로 바꾼다(검사는 부르는 쪽이 ApplicationForm.answer로 했다)
    @Transactional
    fun saveAnswers(activityId: ActivityId, userId: UserId, answers: List<Answer>) =
        applicationFormRepository.saveAnswers(activityId, userId, answers, now())

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)
}

// 질문 목록과 고칠 수 없게 됐는지(신청이 있어 질문을 더할 수만 있다)
data class FormResult(val form: ApplicationForm, val locked: Boolean)

// 요청의 질문 하나. id가 있으면 그 질문을 고친 것이고 없으면 새 질문이다
data class QuestionDraft(
    val id: QuestionId?,
    val kind: QuestionKind,
    val title: String,
    val description: String?,
    val required: Boolean,
    val options: List<String>,
)
