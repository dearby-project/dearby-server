package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_PARTICIPATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_REMINDERS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACK_GROUPS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.reminder.required.ReminderRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.notification.NotificationType
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.OffsetDateTime

// 모집 마감 · 시작 알림(V63). 활동 · 구분 항목 · 참가 기록 · 사용자 표는 읽기만 한다
@Repository
class JooqReminderRepository(private val dslContext: DSLContext) : ReminderRepository {

    override fun findClosingBetween(from: LocalDate, to: LocalDate): List<ActivityId> = dslContext.select(ACTIVITIES.ID)
        .from(ACTIVITIES)
        .where(ACTIVITIES.RECRUIT_TO_DATE.between(from, to), ACTIVITIES.CLOSED_AT.isNull)
        .fetch { it.value1()!! }

    override fun findStartingBetween(from: LocalDate, to: LocalDate): List<ActivityId> =
        dslContext.select(ACTIVITIES.ID)
            .from(ACTIVITIES)
            .where(ACTIVITIES.PERIOD_FROM_DATE.between(from, to))
            .union(
                dslContext.select(ACTIVITY_TRACK_GROUPS.ACTIVITY_ID)
                    .from(ACTIVITY_TRACKS)
                    .join(ACTIVITY_TRACK_GROUPS).on(ACTIVITY_TRACK_GROUPS.ID.eq(ACTIVITY_TRACKS.GROUP_ID))
                    .where(ACTIVITY_TRACKS.PERIOD_FROM_DATE.between(from, to)),
            )
            .fetch { it.value1()!! }

    override fun findSavers(activityId: ActivityId, saveType: String): List<UserId> =
        dslContext.select(ACTIVITY_PARTICIPATIONS.USER_ID)
            .from(ACTIVITY_PARTICIPATIONS)
            .join(USERS).on(USERS.ID.eq(ACTIVITY_PARTICIPATIONS.USER_ID))
            .where(
                ACTIVITY_PARTICIPATIONS.ACTIVITY_ID.eq(activityId),
                ACTIVITY_PARTICIPATIONS.SAVE_TYPE.eq(saveType),
                USERS.DELETED_AT.isNull,
            )
            .fetch { it.value1()!! }

    override fun claim(
        userId: UserId,
        activityId: ActivityId,
        kind: NotificationType,
        key: String,
        at: OffsetDateTime,
    ) = dslContext.insertInto(ACTIVITY_REMINDERS)
        .set(ACTIVITY_REMINDERS.USER_ID, userId)
        .set(ACTIVITY_REMINDERS.ACTIVITY_ID, activityId)
        .set(ACTIVITY_REMINDERS.KIND, kind.name)
        .set(ACTIVITY_REMINDERS.KEY, key)
        .set(ACTIVITY_REMINDERS.SENT_AT, at)
        .onConflictDoNothing()
        .execute() == 1
}
