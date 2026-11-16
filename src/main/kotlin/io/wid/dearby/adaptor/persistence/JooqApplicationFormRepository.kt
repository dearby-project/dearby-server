package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_APPLICATION_ANSWERS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_PARTICIPATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_QUESTIONS
import io.wid.dearby.application.applicationform.required.ApplicationFormRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.applicationform.Answer
import io.wid.dearby.domain.applicationform.ApplicationForm
import io.wid.dearby.domain.applicationform.Question
import io.wid.dearby.domain.applicationform.QuestionKind
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 지원서 질문(activity_questions)과 답(activity_application_answers), V59. 신청이 있는지는 참가 기록(activity_participations)을 읽기만 해서 안다.
// 여러 행에 쓰는 일은 ApplicationFormService · ParticipationService의 트랜잭션 안에서 돈다(활동 행을 먼저 잠근다)
@Repository
class JooqApplicationFormRepository(private val dslContext: DSLContext) : ApplicationFormRepository {

    override fun find(activityId: ActivityId): ApplicationForm = ApplicationForm(
        activityId,
        dslContext.selectFrom(ACTIVITY_QUESTIONS)
            .where(ACTIVITY_QUESTIONS.ACTIVITY_ID.eq(activityId))
            .orderBy(ACTIVITY_QUESTIONS.POSITION)
            .fetch {
                Question(
                    id = it.id!!,
                    kind = QuestionKind.valueOf(it.kind!!),
                    title = it.title!!,
                    description = it.description,
                    required = it.required!!,
                    options = it.options!!.map { option -> option!! },
                )
            },
    )

    // 남는 질문은 값만 고치고(답이 가리키는 행이 남는다) 새 질문은 넣고 빠진 질문은 지운다
    override fun save(form: ApplicationForm, at: OffsetDateTime) {
        dslContext.deleteFrom(ACTIVITY_QUESTIONS)
            .where(ACTIVITY_QUESTIONS.ACTIVITY_ID.eq(form.activityId))
            .and(ACTIVITY_QUESTIONS.ID.notIn(form.questions.map { it.id }))
            .execute()
        form.questions.forEachIndexed { index, question ->
            dslContext.insertInto(ACTIVITY_QUESTIONS)
                .set(ACTIVITY_QUESTIONS.ID, question.id)
                .set(ACTIVITY_QUESTIONS.ACTIVITY_ID, form.activityId)
                .set(ACTIVITY_QUESTIONS.POSITION, index)
                .set(ACTIVITY_QUESTIONS.KIND, question.kind.name)
                .set(ACTIVITY_QUESTIONS.TITLE, question.title)
                .set(ACTIVITY_QUESTIONS.DESCRIPTION, question.description)
                .set(ACTIVITY_QUESTIONS.REQUIRED, question.required)
                .set(ACTIVITY_QUESTIONS.OPTIONS, question.options.toTypedArray<String?>())
                .set(ACTIVITY_QUESTIONS.CREATED_AT, at)
                .onConflict(ACTIVITY_QUESTIONS.ID)
                .doUpdate()
                .set(ACTIVITY_QUESTIONS.POSITION, index)
                .set(ACTIVITY_QUESTIONS.KIND, question.kind.name)
                .set(ACTIVITY_QUESTIONS.TITLE, question.title)
                .set(ACTIVITY_QUESTIONS.DESCRIPTION, question.description)
                .set(ACTIVITY_QUESTIONS.REQUIRED, question.required)
                .set(ACTIVITY_QUESTIONS.OPTIONS, question.options.toTypedArray<String?>())
                .execute()
        }
    }

    override fun hasApplications(activityId: ActivityId): Boolean = dslContext.fetchExists(
        ACTIVITY_PARTICIPATIONS,
        ACTIVITY_PARTICIPATIONS.ACTIVITY_ID.eq(activityId).and(ACTIVITY_PARTICIPATIONS.APPROVAL_STATUS.isNotNull),
    )

    override fun findAnswers(activityId: ActivityId, userId: UserId): List<Answer> = dslContext
        .select(
            ACTIVITY_APPLICATION_ANSWERS.QUESTION_ID,
            ACTIVITY_APPLICATION_ANSWERS.TEXT_VALUE,
            ACTIVITY_APPLICATION_ANSWERS.CHOICES,
        )
        .from(ACTIVITY_APPLICATION_ANSWERS)
        .join(ACTIVITY_QUESTIONS).on(ACTIVITY_QUESTIONS.ID.eq(ACTIVITY_APPLICATION_ANSWERS.QUESTION_ID))
        .where(
            ACTIVITY_APPLICATION_ANSWERS.ACTIVITY_ID.eq(activityId),
            ACTIVITY_APPLICATION_ANSWERS.USER_ID.eq(userId),
        )
        .orderBy(ACTIVITY_QUESTIONS.POSITION)
        .fetch { Answer(it.value1()!!, it.value2(), it.value3()!!.map { choice -> choice!! }) }

    override fun saveAnswers(activityId: ActivityId, userId: UserId, answers: List<Answer>, at: OffsetDateTime) {
        dslContext.deleteFrom(ACTIVITY_APPLICATION_ANSWERS)
            .where(
                ACTIVITY_APPLICATION_ANSWERS.ACTIVITY_ID.eq(activityId),
                ACTIVITY_APPLICATION_ANSWERS.USER_ID.eq(userId),
            )
            .execute()
        answers.forEach {
            dslContext.insertInto(ACTIVITY_APPLICATION_ANSWERS)
                .set(ACTIVITY_APPLICATION_ANSWERS.USER_ID, userId)
                .set(ACTIVITY_APPLICATION_ANSWERS.ACTIVITY_ID, activityId)
                .set(ACTIVITY_APPLICATION_ANSWERS.QUESTION_ID, it.questionId)
                .set(ACTIVITY_APPLICATION_ANSWERS.TEXT_VALUE, it.text)
                .set(ACTIVITY_APPLICATION_ANSWERS.CHOICES, it.choices.toTypedArray<String?>())
                .set(ACTIVITY_APPLICATION_ANSWERS.ANSWERED_AT, at)
                .execute()
        }
    }
}
