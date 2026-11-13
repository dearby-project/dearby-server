package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.NotificationsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.NOTIFICATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.notification.required.NotificationRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.notification.Notification
import io.wid.dearby.domain.notification.NotificationId
import io.wid.dearby.domain.notification.NotificationType
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.impl.DSL
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

// 알림 기록(notifications). data는 jsonb 객체 {"키": "문자열"}이다. 탈퇴 여부는 users를 읽기만 해서 안다
@Repository
class JooqNotificationRepository(private val dslContext: DSLContext, private val jsonMapper: JsonMapper) :
    NotificationRepository {

    // 받는 사람이 있고 탈퇴하지 않았을 때만 넣는다(insert … select 한 문장). 그 사이 계정 행이 지워지면(탈퇴 2년 뒤) 외래 키 위반이라 false
    override fun create(notification: Notification): Boolean = try {
        dslContext.insertInto(
            NOTIFICATIONS,
            NOTIFICATIONS.ID,
            NOTIFICATIONS.USER_ID,
            NOTIFICATIONS.TYPE,
            NOTIFICATIONS.SUBJECT,
            NOTIFICATIONS.MESSAGE,
            NOTIFICATIONS.ICON_URL,
            NOTIFICATIONS.THUMBNAIL_URL,
            NOTIFICATIONS.ACTIVITY_ID,
            NOTIFICATIONS.DATA,
            NOTIFICATIONS.CREATED_AT,
        ).select(
            DSL.select(
                DSL.value(notification.id, NOTIFICATIONS.ID),
                USERS.ID,
                DSL.value(notification.type.name, NOTIFICATIONS.TYPE),
                DSL.value(notification.subject, NOTIFICATIONS.SUBJECT),
                DSL.value(notification.message, NOTIFICATIONS.MESSAGE),
                DSL.value(notification.iconUrl, NOTIFICATIONS.ICON_URL),
                DSL.value(notification.thumbnailUrl, NOTIFICATIONS.THUMBNAIL_URL),
                DSL.value(notification.activityId, NOTIFICATIONS.ACTIVITY_ID),
                DSL.value(JSONB.valueOf(jsonMapper.writeValueAsString(notification.data)), NOTIFICATIONS.DATA),
                DSL.value(notification.createdAt, NOTIFICATIONS.CREATED_AT),
            ).from(USERS).where(USERS.ID.eq(notification.userId), USERS.DELETED_AT.isNull),
        ).execute() == 1
    } catch (e: DataIntegrityViolationException) {
        if (constraintOf(e) != USER_FOREIGN_KEY) throw e
        false
    }

    // 만든 시각이 같으면 id 순이라 쪽을 넘겨도 순서가 흔들리지 않는다
    override fun findPage(userId: UserId, offset: Long, limit: Int): List<Notification> =
        dslContext.selectFrom(NOTIFICATIONS)
            .where(NOTIFICATIONS.USER_ID.eq(userId))
            .orderBy(NOTIFICATIONS.CREATED_AT.desc(), NOTIFICATIONS.ID.desc())
            .limit(limit)
            .offset(offset)
            .fetch { it.toNotification() }

    override fun count(userId: UserId): Int = dslContext.fetchCount(NOTIFICATIONS, NOTIFICATIONS.USER_ID.eq(userId))

    override fun countUnread(userId: UserId): Int =
        dslContext.fetchCount(NOTIFICATIONS, NOTIFICATIONS.USER_ID.eq(userId), NOTIFICATIONS.READ_AT.isNull)

    override fun findForUpdate(userId: UserId, notificationId: NotificationId): Notification? =
        dslContext.selectFrom(NOTIFICATIONS)
            .where(NOTIFICATIONS.ID.eq(notificationId), NOTIFICATIONS.USER_ID.eq(userId))
            .forUpdate()
            .fetchOne()
            ?.toNotification()

    override fun updateReadAt(notification: Notification) {
        dslContext.update(NOTIFICATIONS)
            .set(NOTIFICATIONS.READ_AT, notification.readAt)
            .where(NOTIFICATIONS.ID.eq(notification.id), NOTIFICATIONS.USER_ID.eq(notification.userId))
            .execute()
    }

    override fun markAllRead(userId: UserId, at: OffsetDateTime) {
        dslContext.update(NOTIFICATIONS)
            .set(NOTIFICATIONS.READ_AT, at)
            .where(NOTIFICATIONS.USER_ID.eq(userId), NOTIFICATIONS.READ_AT.isNull)
            .execute()
    }

    override fun deleteOfUsersWithdrawnBefore(before: OffsetDateTime): Int = dslContext.deleteFrom(NOTIFICATIONS)
        .where(NOTIFICATIONS.USER_ID.`in`(DSL.select(USERS.ID).from(USERS).where(USERS.DELETED_AT.lt(before))))
        .execute()

    override fun deleteCreatedBefore(before: OffsetDateTime): Int =
        dslContext.deleteFrom(NOTIFICATIONS).where(NOTIFICATIONS.CREATED_AT.lt(before)).execute()

    // 읽을 때도 Notification의 규칙(길이·예약 키)을 다시 본다. 규칙을 좁히면 옛 행이 목록을 깨므로 넓히기만 한다
    private fun NotificationsRecord.toNotification() = Notification(
        id = id!!,
        userId = userId!!,
        type = NotificationType.valueOf(type!!),
        subject = subject!!,
        message = message!!,
        iconUrl = iconUrl,
        thumbnailUrl = thumbnailUrl,
        activityId = activityId,
        data = jsonMapper.readTree(data!!.data()).properties().associate { (key, value) -> key to value.asString() },
        createdAt = createdAt!!,
        readAt = readAt,
    )

    private companion object {
        const val USER_FOREIGN_KEY = "notifications_user_id_fkey" // PostgreSQL 기본 이름
    }
}
