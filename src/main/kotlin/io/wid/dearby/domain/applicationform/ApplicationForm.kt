package io.wid.dearby.domain.applicationform

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.cleaned
import io.wid.dearby.domain.activity.isDistinct
import io.wid.dearby.domain.activity.isOneLine
import io.wid.dearby.domain.activity.requireValid
import java.util.UUID

typealias QuestionId = UUID

// 지원서 질문(docs/api/participation.md "지원서 질문과 답변", 계약 01-domain "지원서 질문과 답변"): 앱에서 신청받는 활동에 호스트가 두는
// 질문 목록이다. 신청할 때 지원자가 답하고, 답은 지원자 본인과 호스트만 본다. 신청을 받기 시작한 뒤(신청이 하나라도 있으면)에는 질문을
// 더할 수만 있고 고치거나 지울 수 없다(이미 낸 답이 가리키는 질문이 그대로 남는다). 불변이고 바꾸기는 메서드가 새 목록으로 돌려준다(#35)
data class ApplicationForm(val activityId: ActivityId, val questions: List<Question>) {
    init {
        requireValid(questions.size <= MAX_QUESTION_COUNT, "questions")
        requireValid(isDistinct(questions.map { it.id }), "questions")
    }

    /**
     * 질문 목록을 통째로 바꾼다. locked(신청이 있음)면 지금 질문은 모두 같은 내용으로 남아야 하고(순서는 바꿀 수 있다) 새 질문만 더할 수 있다.
     * @throws ConflictException locked인데 지금 질문을 지우거나 고쳤을 때(QUESTIONS_LOCKED, detail에 그 질문 id)
     */
    @Throws(ConflictException::class)
    fun replace(questions: List<Question>, locked: Boolean): ApplicationForm {
        if (locked) {
            val after = questions.associateBy { it.id }
            this.questions.firstOrNull { after[it.id] != it }?.let {
                throw ConflictException(
                    "신청을 받은 뒤에는 질문을 더할 수만 있습니다: ${it.id}",
                    "Questions locked: $activityId ${it.id}",
                    "QUESTIONS_LOCKED",
                )
            }
        }
        return copy(questions = questions)
    }

    /**
     * 지원자의 답을 이 질문 목록으로 검사해 저장할 모양으로 바꾼다. 비운 답(빈 글, 고르지 않음)은 답하지 않은 것으로 본다.
     * 필수 질문에 답이 없으면 받지 않는다(계약 "필수 지원서 질문에 답하지 않으면 신청할 수 없습니다").
     * @throws InvalidInputException 이 활동의 질문이 아닌 id, 같은 질문에 두 번, 형식에 맞지 않는 답(detail에 answers[자리]),
     *   필수 질문에 답이 없을 때(ANSWER_REQUIRED, detail에 그 질문 id)
     */
    @Throws(InvalidInputException::class)
    fun answer(drafts: List<AnswerDraft>): List<Answer> {
        val byId = questions.associateBy { it.id }
        requireValid(isDistinct(drafts.map { it.questionId }), "answers")
        val answers = drafts.mapIndexedNotNull { index, draft ->
            val question = byId[draft.questionId]
                ?: throw InvalidInputException("요청 값이 올바르지 않습니다: answers[$index].questionId")
            question.answer(draft) ?: return@mapIndexedNotNull null
        }
        requireAnswered(answers)
        return answers
    }

    /**
     * 필수 질문에 모두 답했는지 본다(다시 신청할 때 저장된 답으로).
     * @throws InvalidInputException 필수 질문에 답이 없을 때(ANSWER_REQUIRED)
     */
    @Throws(InvalidInputException::class)
    fun requireAnswered(answers: List<Answer>) {
        val answered = answers.map { it.questionId }.toSet()
        questions.firstOrNull { it.required && it.id !in answered }?.let {
            throw InvalidInputException(
                "필수 질문에 답해 주세요: ${it.id}",
                "Answer required: $activityId ${it.id}",
                "ANSWER_REQUIRED",
            )
        }
    }

    companion object {
        const val MAX_QUESTION_COUNT = 30
    }
}

// 질문 하나. 고르는 질문(SINGLE_CHOICE · MULTIPLE_CHOICE)만 선택지를 가진다(2~20개, 겹치지 않게)
data class Question(
    val id: QuestionId,
    val kind: QuestionKind,
    val title: String,
    val description: String?,
    val required: Boolean,
    val options: List<String>,
) {
    init {
        requireValid(isOneLine(title, TITLE_MAX_LENGTH), "questions.title")
        requireValid(description == null || isText(description, DESCRIPTION_MAX_LENGTH), "questions.description")
        if (kind.choice) {
            requireValid(options.size in 2..MAX_OPTION_COUNT, "questions.options")
            requireValid(options.all { isOneLine(it, OPTION_MAX_LENGTH) }, "questions.options")
            requireValid(isDistinct(options.map { it.lowercase() }), "questions.options")
        } else {
            requireValid(options.isEmpty(), "questions.options")
        }
    }

    // 답 하나를 검사한다. 비운 답이면 null(답하지 않음)
    internal fun answer(draft: AnswerDraft): Answer? {
        val text = draft.text?.let(::cleaned)?.takeIf { it.isNotEmpty() }
        val choices = draft.choices.map(::cleaned)
        val valid = if (kind.choice) {
            text == null && choices.all { it in options } && isDistinct(choices) &&
                (kind == QuestionKind.MULTIPLE_CHOICE || choices.size <= 1)
        } else {
            choices.isEmpty() && (text == null || isTextAnswer(text))
        }
        if (!valid) throw InvalidInputException("요청 값이 올바르지 않습니다: answers.$id")
        if (text == null && choices.isEmpty()) return null
        // 고른 것은 선택지 순서로 둔다
        return Answer(id, text, options.filter { it in choices })
    }

    // 글 질문의 답: 짧은 글은 한 줄, 긴 글은 여러 줄, 링크는 https 주소
    private fun isTextAnswer(text: String) = when (kind) {
        QuestionKind.LONG_TEXT -> isText(text, LONG_ANSWER_MAX_LENGTH)
        QuestionKind.LINK -> Activity.isUrl(text)
        else -> isOneLine(text, SHORT_ANSWER_MAX_LENGTH)
    }

    companion object {
        const val TITLE_MAX_LENGTH = 200
        const val DESCRIPTION_MAX_LENGTH = 1000
        const val OPTION_MAX_LENGTH = 100
        const val MAX_OPTION_COUNT = 20
        const val SHORT_ANSWER_MAX_LENGTH = 200
        const val LONG_ANSWER_MAX_LENGTH = 5000

        // 만들 때의 정리(NFC, 앞뒤 공백). 빈 설명은 없는 것으로 본다
        fun create(
            id: QuestionId,
            kind: QuestionKind,
            title: String,
            description: String?,
            required: Boolean,
            options: List<String>,
        ) = Question(
            id,
            kind,
            cleaned(title),
            description?.let(::cleaned)?.ifEmpty { null },
            required,
            options.map(::cleaned),
        )

        // 여러 줄 글: 줄바꿈과 탭만 받는다(그 밖의 제어 문자는 받지 않는다)
        private fun isText(text: String, maxLength: Int) = text.isNotEmpty() &&
            text == text.trim() &&
            text.length <= maxLength &&
            text.none { it.isISOControl() && it != '\n' && it != '\t' }
    }
}

// DB(activity_questions.kind)·JSON에 이름 그대로 쓴다
enum class QuestionKind(val choice: Boolean = false) {
    SHORT_TEXT, // 짧은 글(한 줄, 200자)
    LONG_TEXT, // 긴 글(여러 줄, 5000자)
    SINGLE_CHOICE(choice = true), // 하나 고르기
    MULTIPLE_CHOICE(choice = true), // 여러 개 고르기
    LINK, // 링크(https)
}

// 지원자가 보낸 답 하나(검사 전). 글 질문은 text, 고르는 질문은 choices(선택지 글 그대로)
data class AnswerDraft(val questionId: QuestionId, val text: String?, val choices: List<String>)

// 저장한 답 하나. 고른 것은 선택지의 글로 둔다(신청을 받은 뒤에는 선택지가 바뀌지 않는다)
data class Answer(val questionId: QuestionId, val text: String?, val choices: List<String>)
