package io.wid.dearby.adaptor.web.v1.notifications

import io.wid.dearby.application.notification.NotificationPage
import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.notification.Notification
import io.wid.dearby.domain.notification.NotificationId
import io.wid.dearby.domain.notification.NotificationType
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.UUID

// 알림(docs/api/notification.md). 내 알림은 /me(목록·안 읽은 수·모두 읽음), 알림 하나는 /{notificationId}(읽음)로 가리킨다.
// 시험 알림은 주소의 종류 이름(test)이 토큰 사용자에게 보내는 그 종류의 알림을 가리킨다(/v1/social-links/github와 같은 방식).
// 로그인 필요(@RolesAllowed USER). UUID가 아닌 notificationId는 400(ApiExceptionHandler)
@RestController
@RequestMapping("/v1/notifications")
class NotificationController(private val notificationService: NotificationService) {

    // 내 알림을 최신순으로. page는 0부터, size는 1~100(기본 20). 범위 밖이면 400
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/me")
    fun list(
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
        user: User,
    ) = NotificationListResponse.from(notificationService.list(user.id, page, size))

    // 종 배지의 수
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/me/unread-count")
    fun unreadCount(user: User) = UnreadCountResponse(notificationService.countUnread(user.id))

    // 내 안 읽은 알림을 모두 읽음으로 하고 204. read는 true만 받는다(읽지 않음으로 되돌리기는 없다)
    @RolesAllowed(UserRole.Name.USER)
    @PatchMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun markAllRead(@RequestBody request: NotificationReadRequest, user: User) {
        request.check()
        notificationService.markAllRead(user.id)
    }

    // 내 알림 하나를 읽음으로 하고 204(이미 읽었어도 204). 없거나 다른 사용자의 알림이면 404
    @RolesAllowed(UserRole.Name.USER)
    @PatchMapping("/{notificationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun markRead(
        @PathVariable("notificationId") notificationId: UUID,
        @RequestBody request: NotificationReadRequest,
        user: User,
    ) {
        request.check()
        notificationService.markRead(user.id, notificationId)
    }

    // 내 기기 모두에 시험 알림을 보내고 200과 {sent, removed, failed}. 등록한 기기가 없으면 모두 0이다.
    // 알림이 꺼져 있으면 503 PROVIDER_DISABLED, 보낼 권한(OAuth access token)을 받지 못하면 502
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/test")
    fun sendTest(user: User) = notificationService.sendTest(user.id)
}

// 읽음 표시. 읽지 않음으로 되돌리기는 없어 true만 받는다(false면 400)
data class NotificationReadRequest(val read: Boolean) {
    fun check() {
        if (!read) throw InvalidInputException("요청 값이 올바르지 않습니다: read")
    }
}

// 알림 하나. 글·그림은 보낸 때의 것이다. message는 subject로 시작하고 화면은 그 앞부분을 굵게 그린다
data class NotificationResponse(
    val id: NotificationId,
    val type: NotificationType,
    val subject: String,
    val message: String,
    val iconUrl: String?,
    val thumbnailUrl: String?,
    val activityId: ActivityId?,
    val data: Map<String, String>,
    val createdAt: OffsetDateTime,
    val readAt: OffsetDateTime?,
) {
    companion object {
        fun from(notification: Notification) = NotificationResponse(
            id = notification.id,
            type = notification.type,
            subject = notification.subject,
            message = notification.message,
            iconUrl = notification.iconUrl,
            thumbnailUrl = notification.thumbnailUrl,
            activityId = notification.activityId,
            data = notification.data,
            createdAt = notification.createdAt,
            readAt = notification.readAt,
        )
    }
}

// totalCount는 내 알림 전체 수(쪽과 무관)
data class NotificationListResponse(val items: List<NotificationResponse>, val totalCount: Int) {
    companion object {
        fun from(notificationPage: NotificationPage) = NotificationListResponse(
            notificationPage.notifications.map(NotificationResponse::from),
            notificationPage.totalCount,
        )
    }
}

data class UnreadCountResponse(val unreadCount: Int)
