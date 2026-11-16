package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.RECRUITMENT_ALERTS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.recruitmentalert.required.RecruitmentAlertRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import org.jooq.DSLContext
import org.jooq.impl.DSL.not
import org.jooq.impl.DSL.select
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.LocalDateTime
import java.time.OffsetDateTime

// "열리면 알림"(recruitment_alerts). 모집 상태의 SQL은 RecruitmentConditions 한 벌을 활동 · 프로그램 저장소와 함께 쓴다
@Repository
class JooqRecruitmentAlertRepository(private val dslContext: DSLContext) : RecruitmentAlertRepository {

    override fun save(userId: UserId, activityId: ActivityId, at: OffsetDateTime) {
        try {
            dslContext.insertInto(RECRUITMENT_ALERTS)
                .set(RECRUITMENT_ALERTS.USER_ID, userId)
                .set(RECRUITMENT_ALERTS.ACTIVITY_ID, activityId)
                .set(RECRUITMENT_ALERTS.CREATED_AT, at)
                .onConflictDoNothing()
                .execute()
        } catch (e: DataIntegrityViolationException) {
            when (constraintOf(e)) {
                USER_FOREIGN_KEY -> throw AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: $userId", e)
                ACTIVITY_FOREIGN_KEY -> throw NotFoundException("활동을 찾을 수 없습니다", "Activity not found: $activityId")
                else -> throw e
            }
        }
    }

    override fun delete(userId: UserId, activityId: ActivityId): Boolean = dslContext.deleteFrom(RECRUITMENT_ALERTS)
        .where(RECRUITMENT_ALERTS.USER_ID.eq(userId), RECRUITMENT_ALERTS.ACTIVITY_ID.eq(activityId))
        .execute() == 1

    override fun findAlerted(userId: UserId, activityIds: Collection<ActivityId>): Set<ActivityId> =
        dslContext.select(RECRUITMENT_ALERTS.ACTIVITY_ID)
            .from(RECRUITMENT_ALERTS)
            .where(RECRUITMENT_ALERTS.USER_ID.eq(userId), RECRUITMENT_ALERTS.ACTIVITY_ID.`in`(activityIds))
            .fetchSet(RECRUITMENT_ALERTS.ACTIVITY_ID)
            .filterNotNull()
            .toSet()

    override fun count(activityId: ActivityId): Int = dslContext.fetchCount(
        RECRUITMENT_ALERTS.join(USERS).on(USERS.ID.eq(RECRUITMENT_ALERTS.USER_ID)),
        RECRUITMENT_ALERTS.ACTIVITY_ID.eq(activityId).and(USERS.DELETED_AT.isNull),
    )

    override fun findSettled(now: LocalDateTime, limit: Int): List<Pair<UserId, ActivityId>> =
        dslContext.select(RECRUITMENT_ALERTS.USER_ID, RECRUITMENT_ALERTS.ACTIVITY_ID)
            .from(RECRUITMENT_ALERTS)
            .join(ACTIVITIES).on(ACTIVITIES.ID.eq(RECRUITMENT_ALERTS.ACTIVITY_ID))
            .where(not(RecruitmentConditions.upcoming(now)))
            .orderBy(RECRUITMENT_ALERTS.CREATED_AT, RECRUITMENT_ALERTS.USER_ID, RECRUITMENT_ALERTS.ACTIVITY_ID)
            .limit(limit)
            .fetch { it.value1()!! to it.value2()!! }

    override fun deleteOfUsersWithdrawnBefore(before: OffsetDateTime): Int = dslContext.deleteFrom(RECRUITMENT_ALERTS)
        .where(RECRUITMENT_ALERTS.USER_ID.`in`(select(USERS.ID).from(USERS).where(USERS.DELETED_AT.lt(before))))
        .execute()

    private companion object {
        const val USER_FOREIGN_KEY = "recruitment_alerts_user_id_fkey"
        const val ACTIVITY_FOREIGN_KEY = "recruitment_alerts_activity_id_fkey"
    }
}
