package io.wid.dearby.adaptor.web.v1.pushtokens

import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.domain.notification.DevicePlatform
import io.wid.dearby.domain.notification.PushToken
import io.wid.dearby.domain.notification.PushTokenId
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.UUID

// 알림 받을 기기 토큰(docs/api/notification.md "기기 토큰"). 등록은 토큰을 본문으로 받아 덮어쓰고, 지우기는 등록이 돌려준 id로 가리킨다:
// 토큰을 주소에 넣으면 접근 기록에 남아서다. 로그인 필요(@RolesAllowed USER)
@RestController
@RequestMapping("/v1/push-tokens")
class PushTokenController(private val notificationService: NotificationService) {

    // 200과 저장된 기기 토큰. 같은 토큰을 다시 올리면 id는 그대로다(덮어쓰기라 201이 아니다).
    // 알림이 꺼져 있으면 503 PROVIDER_DISABLED, 토큰이 비었거나 1024자를 넘거나 공백이 있으면 400
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping
    fun register(@RequestBody request: PushTokenRequest, user: User) =
        PushTokenResponse.from(notificationService.register(user.id, request.token, request.platform))

    // 204. 없거나 다른 사용자의 것이어도 204(로그아웃 때 부르므로 다시 불러도 된다). 알림이 꺼져 있어도 지운다
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/{pushTokenId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun unregister(@PathVariable("pushTokenId") pushTokenId: UUID, user: User) =
        notificationService.unregister(user.id, pushTokenId)
}

// token: 기기의 FCM 등록 토큰(웹은 getToken()이 준 값 그대로)
data class PushTokenRequest(val token: String, val platform: DevicePlatform)

// 토큰 값은 돌려주지 않는다(클라이언트가 이미 가지고 있다)
data class PushTokenResponse(val id: PushTokenId, val platform: DevicePlatform, val registeredAt: OffsetDateTime) {
    companion object {
        fun from(pushToken: PushToken) = PushTokenResponse(pushToken.id, pushToken.platform, pushToken.registeredAt)
    }
}
