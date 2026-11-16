package io.wid.dearby.application.applicationform.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.applicationform.Answer
import io.wid.dearby.domain.applicationform.ApplicationForm
import java.time.OffsetDateTime

// 지원서 질문(activity_questions)과 답(activity_application_answers) 저장소. 구현은 adaptor/persistence
interface ApplicationFormRepository {

    // 그 활동의 질문 목록(순서대로). 질문이 없으면 빈 목록
    fun find(activityId: ActivityId): ApplicationForm

    // 질문 목록을 통째로 바꾼다. id가 같은 질문은 그 행을 고치고 새 id는 넣고 없는 질문은 지운다. 시각은 application이 정한다
    fun save(form: ApplicationForm, at: OffsetDateTime)

    // 그 활동에 앱 참여 신청이 하나라도 있는지(참가 기록을 읽기만 한다). 있으면 질문을 더할 수만 있다
    fun hasApplications(activityId: ActivityId): Boolean

    // 그 신청의 답(질문 순서). 없으면 빈 목록
    fun findAnswers(activityId: ActivityId, userId: UserId): List<Answer>

    // 그 신청의 답을 통째로 바꾼다
    fun saveAnswers(activityId: ActivityId, userId: UserId, answers: List<Answer>, at: OffsetDateTime)
}
