package io.wid.dearby.adaptor.web.v1.notifications

import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.domain.notification.NotificationSettings
import io.wid.dearby.domain.notification.NotificationSettingsChange
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

// 내 알림 설정(docs/api/notification.md "알림 설정", 시안 ㉗-d). 바꾼 적이 없으면 모두 켜짐이다. 로그인 필요(@RolesAllowed USER)
@RestController
@RequestMapping("/v1/notification-settings")
class NotificationSettingsController(private val notificationService: NotificationService) {

    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/me")
    fun get(user: User) = NotificationSettingsBody.from(notificationService.settings(user.id))

    // 준 칸만 바꾸고 200과 바꾼 뒤의 설정. 빠진 칸·null은 그대로 둔다
    @RolesAllowed(UserRole.Name.USER)
    @PatchMapping("/me")
    fun change(@RequestBody request: NotificationSettingsPatchRequest, user: User) = NotificationSettingsBody.from(
        notificationService.changeSettings(
            user.id,
            NotificationSettingsChange(request.newRecruitment, request.stageQuestion, request.eventInProgress),
        ),
    )
}

// newRecruitment: 새 모집 알림, stageQuestion: 선발 결과 묻기, eventInProgress: 행사 진행 중 표시(서버는 보내기에 쓰지 않는다)
data class NotificationSettingsBody(
    val newRecruitment: Boolean,
    val stageQuestion: Boolean,
    val eventInProgress: Boolean,
) {
    companion object {
        fun from(settings: NotificationSettings) =
            NotificationSettingsBody(settings.newRecruitment, settings.stageQuestion, settings.eventInProgress)
    }
}

data class NotificationSettingsPatchRequest(
    val newRecruitment: Boolean? = null,
    val stageQuestion: Boolean? = null,
    val eventInProgress: Boolean? = null,
)
