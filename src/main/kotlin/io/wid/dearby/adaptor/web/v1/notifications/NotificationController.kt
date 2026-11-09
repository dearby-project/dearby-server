package io.wid.dearby.adaptor.web.v1.notifications

import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

// 알림(docs/api/notification.md "시험 알림"). 주소의 종류 이름(test)이 토큰 사용자에게 보내는 그 종류의 알림을 가리킨다
// (/v1/social-links/github와 같은 방식). 로그인 필요(@RolesAllowed USER)
@RestController
@RequestMapping("/v1/notifications")
class NotificationController(private val notificationService: NotificationService) {

    // 내 기기 모두에 시험 알림을 보내고 200과 {sent, removed, failed}. 등록한 기기가 없으면 모두 0이다.
    // 알림이 꺼져 있으면 503 PROVIDER_DISABLED, 보낼 권한(OAuth access token)을 받지 못하면 502
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/test")
    fun sendTest(user: User) = notificationService.sendTest(user.id)
}
