package io.wid.dearby.application.assignment.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.assignment.Assignment
import io.wid.dearby.domain.assignment.AssignmentId
import io.wid.dearby.domain.assignment.Chapter
import io.wid.dearby.domain.assignment.Submission
import java.time.LocalDate
import java.time.OffsetDateTime

// 챕터 · 과제 · 낸 것 저장소. 구현은 adaptor/persistence
@Suppress("TooManyFunctions") // 함수 하나가 쿼리 하나다
interface AssignmentRepository {

    // 그 활동의 챕터(순서대로)
    fun findChapters(activityId: ActivityId): List<Chapter>

    // 챕터를 통째로 바꾼다(id가 같은 챕터는 고치고 없는 챕터는 지운다: 그 과제는 챕터 없이 남는다)
    fun saveChapters(activityId: ActivityId, chapters: List<Chapter>, at: OffsetDateTime)

    // 그 활동들의 과제(마감 순)
    fun findAll(activityIds: Collection<ActivityId>): List<Assignment>

    fun find(id: AssignmentId): Assignment?

    // 넣거나 고친다. dueChanged면 마감 알림을 다시 보내도록 보낸 때를 비운다
    fun save(assignment: Assignment, at: OffsetDateTime, dueChanged: Boolean)

    fun delete(id: AssignmentId)

    // 마감 알림을 보낸 것으로 표시한다(아직 보내지 않은 것만). 이번에 표시했으면 true(서버가 여럿이어도 한 번만 보낸다)
    fun claimReminder(id: AssignmentId, at: OffsetDateTime): Boolean

    // 마감 알림을 아직 보내지 않은 과제 가운데 마감 날짜가 그 사이인 것
    fun findUnreminded(from: LocalDate, to: LocalDate): List<Assignment>

    // 그 과제들에 낸 것(userId가 있으면 그 사람 것만)
    fun findSubmissions(assignmentIds: Collection<AssignmentId>, userId: UserId?): List<Submission>

    fun saveSubmission(submission: Submission, activityId: ActivityId)

    fun deleteSubmission(assignmentId: AssignmentId, userId: UserId)
}
