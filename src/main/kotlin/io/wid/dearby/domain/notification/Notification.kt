package io.wid.dearby.domain.notification

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import java.time.OffsetDateTime
import java.util.UUID

typealias NotificationId = UUID

// 알림 하나(docs/api/notification.md "알림 기록"). 받는 사람에게 보낸 때의 글이다: 이름·그림이 나중에 바뀌어도 그대로 둔다.
// 다른 도메인이 글을 지어 남기고(NotificationService.notify) 알림은 저장·푸시·읽음만 한다. 글은 다른 도메인이 지으므로
// 어긋난 값은 사용자 입력이 아니라 코드 실수라 require로 막는다(500)
data class Notification(
    val id: NotificationId,
    val userId: UserId, // 받는 사람
    val type: NotificationType,
    val subject: String, // 목록 한 줄에서 굵게 그릴 앞부분(활동·조직·사람 이름)
    val message: String, // 목록 한 줄의 글. subject로 시작한다
    val iconUrl: String?, // 왼쪽 원형 그림(조직 로고 등). 없으면 화면이 subject의 첫 글자로 그린다
    val thumbnailUrl: String?, // 오른쪽 썸네일(프로그램 커버)
    val activityId: ActivityId?, // 누르면 열 활동
    val data: Map<String, String>, // 종류마다의 키·값(STAGE_QUESTION의 scheduleId 등). 푸시 data에도 그대로 싣는다
    val createdAt: OffsetDateTime,
    val readAt: OffsetDateTime?,
) {
    init {
        require(subject.isNotBlank() && subject.length <= MAX_SUBJECT_LENGTH) {
            "Notification subject blank or too long"
        }
        require(message.startsWith(subject) && message.length <= MAX_MESSAGE_LENGTH) {
            "Notification message must start with subject and fit $MAX_MESSAGE_LENGTH"
        }
        require(data.keys.none(::reserved)) { "Notification data uses a reserved key" }
    }

    // 읽음으로 한다. 이미 읽었으면 처음 읽은 시각을 둔다
    fun read(at: OffsetDateTime) = if (readAt == null) copy(readAt = at) else this

    companion object {
        const val MAX_SUBJECT_LENGTH = 200 // notifications.subject와 같다
        const val MAX_MESSAGE_LENGTH = 500 // notifications.message와 같다

        // 푸시 data에서 알림이 채우는 키(type · notificationId · activityId, Android는 title · body도)와
        // FCM이 쓰지 말라고 한 키(from · message_type, google. · gcm.으로 시작하는 키, FCM Message.data 문서)
        private val PUSH_KEYS = setOf("type", "notificationId", "activityId", "title", "body", "from", "message_type")

        private fun reserved(key: String) = key in PUSH_KEYS || key.startsWith("google.") || key.startsWith("gcm.")
    }
}
