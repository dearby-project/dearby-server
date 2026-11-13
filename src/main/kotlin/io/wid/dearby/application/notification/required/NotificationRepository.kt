package io.wid.dearby.application.notification.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.notification.Notification
import io.wid.dearby.domain.notification.NotificationId
import java.time.OffsetDateTime

// 알림 기록 저장소. 구현은 adaptor/persistence
interface NotificationRepository {

    // 받는 사람이 탈퇴하지 않았을 때만 넣는다. 넣었으면 true, 탈퇴했거나 계정이 없으면 false(문장 하나)
    fun create(notification: Notification): Boolean

    // 그 사용자의 알림을 최신순(만든 시각, 같으면 id 내림차순)으로 offset부터 limit개
    fun findPage(userId: UserId, offset: Long, limit: Int): List<Notification>

    fun count(userId: UserId): Int

    fun countUnread(userId: UserId): Int

    // 그 사용자의 알림 하나를 잠가 불러온다. 없거나 다른 사용자의 것이면 null
    fun findForUpdate(userId: UserId, notificationId: NotificationId): Notification?

    // 읽은 시각을 쓴다
    fun updateReadAt(notification: Notification)

    // 그 사용자의 안 읽은 알림을 모두 읽음으로. Notification.read와 같은 규칙(이미 읽은 것은 처음 읽은 시각을 둔다)을
    // 안 읽은 것만 바꾸는 문장 하나로 한다(수백 건을 불러와 하나씩 바꾸지 않는다)
    fun markAllRead(userId: UserId, at: OffsetDateTime)

    // 그 시각 전에 탈퇴한 계정의 알림을 지우고 그 수를 돌려준다
    fun deleteOfUsersWithdrawnBefore(before: OffsetDateTime): Int

    // 그 시각 전에 만든 알림을 지우고 그 수를 돌려준다
    fun deleteCreatedBefore(before: OffsetDateTime): Int
}
