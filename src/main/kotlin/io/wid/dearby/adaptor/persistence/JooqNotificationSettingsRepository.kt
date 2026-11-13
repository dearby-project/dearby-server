package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.NotificationSettingsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.NOTIFICATION_SETTINGS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.notification.required.NotificationSettingsRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.notification.NotificationSettings
import io.wid.dearby.domain.notification.NotificationSettingsChange
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 알림 설정(notification_settings). 행이 없으면 기본값(모두 켜짐)이고, 바꿀 때 준 칸만 넣거나 덮어쓴다(insert … on conflict 한 문장)
@Repository
class JooqNotificationSettingsRepository(private val dslContext: DSLContext) : NotificationSettingsRepository {

    override fun find(userId: UserId): NotificationSettings = dslContext.selectFrom(NOTIFICATION_SETTINGS)
        .where(NOTIFICATION_SETTINGS.USER_ID.eq(userId))
        .fetchOne()
        ?.toSettings()
        ?: NotificationSettings()

    // 바꿀 칸이 없으면 행을 만들지 않고 지금 값을 준다. 사용자 외래 키 위반은 계정이 지워진 것이다(토큰은 1분 동안 남는다)
    override fun update(userId: UserId, change: NotificationSettingsChange): NotificationSettings {
        val changed = buildMap<Field<*>, Boolean> {
            change.newRecruitment?.let { put(NOTIFICATION_SETTINGS.NEW_RECRUITMENT, it) }
            change.stageQuestion?.let { put(NOTIFICATION_SETTINGS.STAGE_QUESTION, it) }
            change.eventInProgress?.let { put(NOTIFICATION_SETTINGS.EVENT_IN_PROGRESS, it) }
        }
        if (changed.isEmpty()) return find(userId)
        return try {
            dslContext.insertInto(NOTIFICATION_SETTINGS)
                .set(NOTIFICATION_SETTINGS.USER_ID, userId)
                .set(changed)
                .onConflict(NOTIFICATION_SETTINGS.USER_ID)
                .doUpdate()
                .set(changed)
                .returning()
                .fetchSingle()
                .toSettings()
        } catch (e: DataIntegrityViolationException) {
            if (constraintOf(e) != USER_FOREIGN_KEY) throw e
            throw AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: $userId", e)
        }
    }

    override fun deleteOfUsersWithdrawnBefore(before: OffsetDateTime): Int = dslContext
        .deleteFrom(NOTIFICATION_SETTINGS)
        .where(
            NOTIFICATION_SETTINGS.USER_ID.`in`(DSL.select(USERS.ID).from(USERS).where(USERS.DELETED_AT.lt(before))),
        )
        .execute()

    private fun NotificationSettingsRecord.toSettings() = NotificationSettings(
        newRecruitment = newRecruitment!!,
        stageQuestion = stageQuestion!!,
        eventInProgress = eventInProgress!!,
    )

    private companion object {
        const val USER_FOREIGN_KEY = "notification_settings_user_id_fkey" // PostgreSQL 기본 이름
    }
}
