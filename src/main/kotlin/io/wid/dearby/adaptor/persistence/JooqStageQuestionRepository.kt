package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_PARTICIPATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULE_GROUPS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULE_STATUS_OPTIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.STAGE_QUESTIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.reminder.required.StageQuestionRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.StatusKind
import io.wid.dearby.domain.participation.SaveType
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.OffsetDateTime

// 선발 결과 묻기 알림(V69). 참가 기록 · 일정 · 상태 선택지 · 사용자 표는 읽기만 한다
@Repository
class JooqStageQuestionRepository(private val dslContext: DSLContext) : StageQuestionRepository {

    override fun findCandidates(from: LocalDate, to: LocalDate): List<Pair<UserId, ActivityId>> =
        dslContext.selectDistinct(ACTIVITY_PARTICIPATIONS.USER_ID, ACTIVITY_PARTICIPATIONS.ACTIVITY_ID)
            .from(ACTIVITY_PARTICIPATIONS)
            .join(USERS).on(USERS.ID.eq(ACTIVITY_PARTICIPATIONS.USER_ID))
            .join(
                ACTIVITY_SCHEDULE_GROUPS,
            ).on(ACTIVITY_SCHEDULE_GROUPS.ACTIVITY_ID.eq(ACTIVITY_PARTICIPATIONS.ACTIVITY_ID))
            .join(ACTIVITY_SCHEDULES).on(ACTIVITY_SCHEDULES.GROUP_ID.eq(ACTIVITY_SCHEDULE_GROUPS.ID))
            .where(
                ACTIVITY_PARTICIPATIONS.SAVE_TYPE.eq(SaveType.APPLIED.name),
                ACTIVITY_PARTICIPATIONS.APPROVAL_STATUS.isNull,
                USERS.DELETED_AT.isNull,
                ACTIVITY_SCHEDULES.PHASE.eq(SchedulePhase.SELECTION.name),
                ACTIVITY_SCHEDULES.FROM_DATE.between(from, to),
                DSL.exists(
                    DSL.selectOne()
                        .from(ACTIVITY_SCHEDULE_STATUS_OPTIONS)
                        .where(
                            ACTIVITY_SCHEDULE_STATUS_OPTIONS.SCHEDULE_ID.eq(ACTIVITY_SCHEDULES.ID),
                            ACTIVITY_SCHEDULE_STATUS_OPTIONS.KIND.eq(StatusKind.PASSED.name),
                        ),
                ),
            )
            .fetch { it.value1()!! to it.value2()!! }

    override fun firstSentAt(userId: UserId, scheduleId: ScheduleId): OffsetDateTime? =
        dslContext.select(STAGE_QUESTIONS.SENT_AT)
            .from(STAGE_QUESTIONS)
            .where(
                STAGE_QUESTIONS.USER_ID.eq(userId),
                STAGE_QUESTIONS.SCHEDULE_ID.eq(scheduleId),
                STAGE_QUESTIONS.ROUND.eq(FIRST_ROUND),
            )
            .fetchOne(STAGE_QUESTIONS.SENT_AT)

    override fun claim(userId: UserId, scheduleId: ScheduleId, round: Int, at: OffsetDateTime) =
        dslContext.insertInto(STAGE_QUESTIONS)
            .set(STAGE_QUESTIONS.USER_ID, userId)
            .set(STAGE_QUESTIONS.SCHEDULE_ID, scheduleId)
            .set(STAGE_QUESTIONS.ROUND, round.toShort())
            .set(STAGE_QUESTIONS.SENT_AT, at)
            .onConflictDoNothing()
            .execute() == 1

    private companion object {
        const val FIRST_ROUND: Short = 1
    }
}
