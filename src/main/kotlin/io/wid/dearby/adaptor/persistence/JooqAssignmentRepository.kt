package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ActivityAssignmentsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_ASSIGNMENTS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_ASSIGNMENT_SUBMISSIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_ASSIGNMENT_TRACKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_CHAPTERS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_CHAPTER_SCHEDULES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACK_GROUPS
import io.wid.dearby.application.assignment.required.AssignmentRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.activity.TrackTarget
import io.wid.dearby.domain.assignment.Assignment
import io.wid.dearby.domain.assignment.AssignmentId
import io.wid.dearby.domain.assignment.Chapter
import io.wid.dearby.domain.assignment.Submission
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL.noCondition
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 챕터(activity_chapters · activity_chapter_schedules)와 과제(activity_assignments · activity_assignment_tracks), 낸 것
// (activity_assignment_submissions), V62. 여러 표에 쓰는 일은 AssignmentService의 트랜잭션 안에서 돈다(활동 행을 먼저 잠근다)
@Repository
@Suppress("TooManyFunctions") // 함수 하나가 쿼리 하나다
class JooqAssignmentRepository(private val dslContext: DSLContext) : AssignmentRepository {

    override fun findChapters(activityId: ActivityId): List<Chapter> {
        val schedules = dslContext.select(ACTIVITY_CHAPTER_SCHEDULES.CHAPTER_ID, ACTIVITY_CHAPTER_SCHEDULES.SCHEDULE_ID)
            .from(ACTIVITY_CHAPTER_SCHEDULES)
            .join(ACTIVITY_CHAPTERS).on(ACTIVITY_CHAPTERS.ID.eq(ACTIVITY_CHAPTER_SCHEDULES.CHAPTER_ID))
            .where(ACTIVITY_CHAPTERS.ACTIVITY_ID.eq(activityId))
            .fetchGroups({ it.value1()!! }, { it.value2()!! })
        return dslContext.selectFrom(ACTIVITY_CHAPTERS)
            .where(ACTIVITY_CHAPTERS.ACTIVITY_ID.eq(activityId))
            .orderBy(ACTIVITY_CHAPTERS.POSITION)
            .fetch { Chapter(it.id!!, it.name!!, schedules[it.id].orEmpty()) }
    }

    override fun saveChapters(activityId: ActivityId, chapters: List<Chapter>, at: OffsetDateTime) {
        dslContext.deleteFrom(ACTIVITY_CHAPTERS)
            .where(ACTIVITY_CHAPTERS.ACTIVITY_ID.eq(activityId), ACTIVITY_CHAPTERS.ID.notIn(chapters.map { it.id }))
            .execute()
        chapters.forEachIndexed { index, chapter ->
            dslContext.insertInto(ACTIVITY_CHAPTERS)
                .set(ACTIVITY_CHAPTERS.ID, chapter.id)
                .set(ACTIVITY_CHAPTERS.ACTIVITY_ID, activityId)
                .set(ACTIVITY_CHAPTERS.POSITION, index)
                .set(ACTIVITY_CHAPTERS.NAME, chapter.name)
                .set(ACTIVITY_CHAPTERS.CREATED_AT, at)
                .onConflict(ACTIVITY_CHAPTERS.ID)
                .doUpdate()
                .set(ACTIVITY_CHAPTERS.POSITION, index)
                .set(ACTIVITY_CHAPTERS.NAME, chapter.name)
                .execute()
        }
        dslContext.deleteFrom(ACTIVITY_CHAPTER_SCHEDULES)
            .where(ACTIVITY_CHAPTER_SCHEDULES.CHAPTER_ID.`in`(chapters.map { it.id }))
            .execute()
        chapters.forEach { chapter ->
            chapter.scheduleIds.forEach {
                dslContext.insertInto(ACTIVITY_CHAPTER_SCHEDULES)
                    .set(ACTIVITY_CHAPTER_SCHEDULES.SCHEDULE_ID, it)
                    .set(ACTIVITY_CHAPTER_SCHEDULES.CHAPTER_ID, chapter.id)
                    .execute()
            }
        }
    }

    override fun findAll(activityIds: Collection<ActivityId>): List<Assignment> =
        assignments(ACTIVITY_ASSIGNMENTS.ACTIVITY_ID.`in`(activityIds))

    override fun find(id: AssignmentId): Assignment? = assignments(ACTIVITY_ASSIGNMENTS.ID.eq(id)).singleOrNull()

    override fun findUnreminded(from: LocalDate, to: LocalDate): List<Assignment> = assignments(
        ACTIVITY_ASSIGNMENTS.REMINDED_AT.isNull.and(ACTIVITY_ASSIGNMENTS.DUE_DATE.between(from, to)),
    )

    override fun save(assignment: Assignment, at: OffsetDateTime, dueChanged: Boolean) {
        val values = mapOf(
            ACTIVITY_ASSIGNMENTS.CHAPTER_ID to assignment.chapterId,
            ACTIVITY_ASSIGNMENTS.TITLE to assignment.title,
            ACTIVITY_ASSIGNMENTS.DESCRIPTION to assignment.description,
            ACTIVITY_ASSIGNMENTS.HOW_TO_SUBMIT to assignment.howToSubmit,
            ACTIVITY_ASSIGNMENTS.OPENS_DATE to assignment.opensAt?.date,
            ACTIVITY_ASSIGNMENTS.OPENS_TIME to assignment.opensAt?.time,
            ACTIVITY_ASSIGNMENTS.DUE_DATE to assignment.dueAt.date,
            ACTIVITY_ASSIGNMENTS.DUE_TIME to assignment.dueAt.time,
            ACTIVITY_ASSIGNMENTS.ACCEPT_LATE to assignment.acceptLate,
            ACTIVITY_ASSIGNMENTS.UPDATED_AT to at,
        )
        val update = dslContext.insertInto(ACTIVITY_ASSIGNMENTS)
            .set(ACTIVITY_ASSIGNMENTS.ID, assignment.id)
            .set(ACTIVITY_ASSIGNMENTS.ACTIVITY_ID, assignment.activityId)
            .set(ACTIVITY_ASSIGNMENTS.CREATED_AT, at)
            .set(values)
            .onConflict(ACTIVITY_ASSIGNMENTS.ID)
            .doUpdate()
            .set(values)
        if (dueChanged) {
            update.set(
                ACTIVITY_ASSIGNMENTS.REMINDED_AT,
                null as OffsetDateTime?,
            ).execute()
        } else {
            update.execute()
        }
        dslContext.deleteFrom(ACTIVITY_ASSIGNMENT_TRACKS)
            .where(ACTIVITY_ASSIGNMENT_TRACKS.ASSIGNMENT_ID.eq(assignment.id))
            .execute()
        assignment.target.trackIds.forEach {
            dslContext.insertInto(ACTIVITY_ASSIGNMENT_TRACKS)
                .set(ACTIVITY_ASSIGNMENT_TRACKS.ASSIGNMENT_ID, assignment.id)
                .set(ACTIVITY_ASSIGNMENT_TRACKS.TRACK_ID, it)
                .execute()
        }
    }

    override fun delete(id: AssignmentId) {
        dslContext.deleteFrom(ACTIVITY_ASSIGNMENTS).where(ACTIVITY_ASSIGNMENTS.ID.eq(id)).execute()
    }

    override fun claimReminder(id: AssignmentId, at: OffsetDateTime): Boolean = dslContext.update(ACTIVITY_ASSIGNMENTS)
        .set(ACTIVITY_ASSIGNMENTS.REMINDED_AT, at)
        .where(ACTIVITY_ASSIGNMENTS.ID.eq(id), ACTIVITY_ASSIGNMENTS.REMINDED_AT.isNull)
        .execute() == 1

    override fun findSubmissions(assignmentIds: Collection<AssignmentId>, userId: UserId?): List<Submission> =
        dslContext.selectFrom(ACTIVITY_ASSIGNMENT_SUBMISSIONS)
            .where(
                ACTIVITY_ASSIGNMENT_SUBMISSIONS.ASSIGNMENT_ID.`in`(assignmentIds),
                userId?.let(ACTIVITY_ASSIGNMENT_SUBMISSIONS.USER_ID::eq) ?: noCondition(),
            )
            .orderBy(ACTIVITY_ASSIGNMENT_SUBMISSIONS.SUBMITTED_AT)
            .fetch {
                Submission(
                    it.assignmentId!!,
                    it.userId!!,
                    it.links!!.map { link -> link!! },
                    it.memo,
                    it.submittedAt!!.withOffsetSameInstant(ZoneOffset.UTC),
                    it.late!!,
                )
            }

    override fun saveSubmission(submission: Submission, activityId: ActivityId) {
        val links = submission.links.toTypedArray<String?>()
        dslContext.insertInto(ACTIVITY_ASSIGNMENT_SUBMISSIONS)
            .set(ACTIVITY_ASSIGNMENT_SUBMISSIONS.ASSIGNMENT_ID, submission.assignmentId)
            .set(ACTIVITY_ASSIGNMENT_SUBMISSIONS.USER_ID, submission.userId)
            .set(ACTIVITY_ASSIGNMENT_SUBMISSIONS.ACTIVITY_ID, activityId)
            .set(ACTIVITY_ASSIGNMENT_SUBMISSIONS.LINKS, links)
            .set(ACTIVITY_ASSIGNMENT_SUBMISSIONS.MEMO, submission.memo)
            .set(ACTIVITY_ASSIGNMENT_SUBMISSIONS.SUBMITTED_AT, submission.submittedAt)
            .set(ACTIVITY_ASSIGNMENT_SUBMISSIONS.LATE, submission.late)
            .onConflict(ACTIVITY_ASSIGNMENT_SUBMISSIONS.ASSIGNMENT_ID, ACTIVITY_ASSIGNMENT_SUBMISSIONS.USER_ID)
            .doUpdate()
            .set(ACTIVITY_ASSIGNMENT_SUBMISSIONS.LINKS, links)
            .set(ACTIVITY_ASSIGNMENT_SUBMISSIONS.MEMO, submission.memo)
            .set(ACTIVITY_ASSIGNMENT_SUBMISSIONS.SUBMITTED_AT, submission.submittedAt)
            .set(ACTIVITY_ASSIGNMENT_SUBMISSIONS.LATE, submission.late)
            .execute()
    }

    override fun deleteSubmission(assignmentId: AssignmentId, userId: UserId) {
        dslContext.deleteFrom(ACTIVITY_ASSIGNMENT_SUBMISSIONS)
            .where(
                ACTIVITY_ASSIGNMENT_SUBMISSIONS.ASSIGNMENT_ID.eq(assignmentId),
                ACTIVITY_ASSIGNMENT_SUBMISSIONS.USER_ID.eq(userId),
            )
            .execute()
    }

    // 과제와 대상 트랙(묶음 순서, 묶음 안에서는 항목 순서). 마감 순(같으면 만든 순)
    private fun assignments(condition: Condition): List<Assignment> {
        val rows = dslContext.selectFrom(ACTIVITY_ASSIGNMENTS)
            .where(condition)
            .orderBy(
                ACTIVITY_ASSIGNMENTS.DUE_DATE,
                ACTIVITY_ASSIGNMENTS.DUE_TIME.nullsLast(),
                ACTIVITY_ASSIGNMENTS.CREATED_AT,
                ACTIVITY_ASSIGNMENTS.ID,
            )
            .fetch()
        if (rows.isEmpty()) return emptyList()
        val tracks: Map<AssignmentId, List<TrackId>> = dslContext
            .select(ACTIVITY_ASSIGNMENT_TRACKS.ASSIGNMENT_ID, ACTIVITY_ASSIGNMENT_TRACKS.TRACK_ID)
            .from(ACTIVITY_ASSIGNMENT_TRACKS)
            .join(ACTIVITY_TRACKS).on(ACTIVITY_TRACKS.ID.eq(ACTIVITY_ASSIGNMENT_TRACKS.TRACK_ID))
            .join(ACTIVITY_TRACK_GROUPS).on(ACTIVITY_TRACK_GROUPS.ID.eq(ACTIVITY_TRACKS.GROUP_ID))
            .where(ACTIVITY_ASSIGNMENT_TRACKS.ASSIGNMENT_ID.`in`(rows.map { it.id }))
            .orderBy(ACTIVITY_TRACK_GROUPS.POSITION, ACTIVITY_TRACKS.POSITION)
            .fetchGroups({ it.value1()!! }, { it.value2()!! })
        return rows.map { it.toAssignment(tracks[it.id].orEmpty()) }
    }

    private fun ActivityAssignmentsRecord.toAssignment(trackIds: List<TrackId>) = Assignment(
        id = id!!,
        activityId = activityId!!,
        chapterId = chapterId,
        title = title!!,
        description = description,
        howToSubmit = howToSubmit,
        opensAt = opensDate?.let { Moment(it, opensTime) },
        dueAt = Moment(dueDate!!, dueTime),
        acceptLate = acceptLate!!,
        target = TrackTarget(trackIds),
    )
}
