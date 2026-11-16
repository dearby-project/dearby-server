package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_CONTACT_SHARES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_CONTACT_SHARE_ASKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_CONTACT_SHARE_SETTINGS
import io.wid.dearby.application.contactshare.required.ContactShareRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import org.jooq.DSLContext
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 참가자 목록에서 공유(activity_contact_share_settings, activity_contact_shares, activity_contact_share_asks)
@Repository
class JooqContactShareRepository(private val dslContext: DSLContext) : ContactShareRepository {

    override fun isEnabled(activityId: ActivityId): Boolean = dslContext.select(ACTIVITY_CONTACT_SHARE_SETTINGS.ENABLED)
        .from(ACTIVITY_CONTACT_SHARE_SETTINGS)
        .where(ACTIVITY_CONTACT_SHARE_SETTINGS.ACTIVITY_ID.eq(activityId))
        .fetchOne(ACTIVITY_CONTACT_SHARE_SETTINGS.ENABLED) ?: false

    override fun saveEnabled(activityId: ActivityId, enabled: Boolean, by: UserId, at: OffsetDateTime) {
        dslContext.insertInto(ACTIVITY_CONTACT_SHARE_SETTINGS)
            .set(ACTIVITY_CONTACT_SHARE_SETTINGS.ACTIVITY_ID, activityId)
            .set(ACTIVITY_CONTACT_SHARE_SETTINGS.ENABLED, enabled)
            .set(ACTIVITY_CONTACT_SHARE_SETTINGS.UPDATED_BY, by)
            .set(ACTIVITY_CONTACT_SHARE_SETTINGS.UPDATED_AT, at)
            .onConflict(ACTIVITY_CONTACT_SHARE_SETTINGS.ACTIVITY_ID)
            .doUpdate()
            .set(ACTIVITY_CONTACT_SHARE_SETTINGS.ENABLED, enabled)
            .set(ACTIVITY_CONTACT_SHARE_SETTINGS.UPDATED_BY, by)
            .set(ACTIVITY_CONTACT_SHARE_SETTINGS.UPDATED_AT, at)
            .execute()
    }

    override fun show(userId: UserId, activityId: ActivityId, at: OffsetDateTime): Boolean = try {
        dslContext.insertInto(ACTIVITY_CONTACT_SHARES)
            .set(ACTIVITY_CONTACT_SHARES.USER_ID, userId)
            .set(ACTIVITY_CONTACT_SHARES.ACTIVITY_ID, activityId)
            .set(ACTIVITY_CONTACT_SHARES.CREATED_AT, at)
            .onConflictDoNothing()
            .execute()
        true
    } catch (e: DataIntegrityViolationException) {
        if (constraintOf(e) != PARTICIPATION_FOREIGN_KEY) throw e
        false
    }

    override fun hide(userId: UserId, activityId: ActivityId) {
        dslContext.deleteFrom(ACTIVITY_CONTACT_SHARES)
            .where(ACTIVITY_CONTACT_SHARES.USER_ID.eq(userId), ACTIVITY_CONTACT_SHARES.ACTIVITY_ID.eq(activityId))
            .execute()
    }

    override fun isShown(userId: UserId, activityId: ActivityId): Boolean = dslContext.fetchExists(
        ACTIVITY_CONTACT_SHARES,
        ACTIVITY_CONTACT_SHARES.USER_ID.eq(userId).and(ACTIVITY_CONTACT_SHARES.ACTIVITY_ID.eq(activityId)),
    )

    override fun findShown(activityId: ActivityId): List<UserId> = dslContext.select(ACTIVITY_CONTACT_SHARES.USER_ID)
        .from(ACTIVITY_CONTACT_SHARES)
        .where(ACTIVITY_CONTACT_SHARES.ACTIVITY_ID.eq(activityId))
        .orderBy(ACTIVITY_CONTACT_SHARES.CREATED_AT, ACTIVITY_CONTACT_SHARES.USER_ID)
        .fetch { it.value1()!! }

    override fun findSharedTogether(a: UserId, b: UserId): List<ActivityId> {
        val other = ACTIVITY_CONTACT_SHARES.`as`("other")
        return dslContext.select(ACTIVITY_CONTACT_SHARES.ACTIVITY_ID)
            .from(ACTIVITY_CONTACT_SHARES)
            .join(other).on(other.ACTIVITY_ID.eq(ACTIVITY_CONTACT_SHARES.ACTIVITY_ID))
            .where(ACTIVITY_CONTACT_SHARES.USER_ID.eq(a), other.USER_ID.eq(b))
            .fetch { it.value1()!! }
    }

    override fun markAsked(userId: UserId, activityId: ActivityId, at: OffsetDateTime): Boolean = try {
        dslContext.insertInto(ACTIVITY_CONTACT_SHARE_ASKS)
            .set(ACTIVITY_CONTACT_SHARE_ASKS.USER_ID, userId)
            .set(ACTIVITY_CONTACT_SHARE_ASKS.ACTIVITY_ID, activityId)
            .set(ACTIVITY_CONTACT_SHARE_ASKS.ASKED_AT, at)
            .onConflictDoNothing()
            .execute()
        true
    } catch (e: DataIntegrityViolationException) {
        if (constraintOf(e) != ASK_PARTICIPATION_FOREIGN_KEY) throw e
        false
    }

    override fun isAsked(userId: UserId, activityId: ActivityId): Boolean = dslContext.fetchExists(
        ACTIVITY_CONTACT_SHARE_ASKS,
        ACTIVITY_CONTACT_SHARE_ASKS.USER_ID.eq(userId).and(ACTIVITY_CONTACT_SHARE_ASKS.ACTIVITY_ID.eq(activityId)),
    )

    private companion object {
        const val PARTICIPATION_FOREIGN_KEY = "activity_contact_shares_participation_fkey"
        const val ASK_PARTICIPATION_FOREIGN_KEY = "activity_contact_share_asks_participation_fkey"
    }
}
