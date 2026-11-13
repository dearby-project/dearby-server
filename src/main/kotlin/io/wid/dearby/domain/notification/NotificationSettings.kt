package io.wid.dearby.domain.notification

// 사용자의 알림 설정(docs/api/notification.md "알림 설정", 시안 ㉗-d). 처음에는 모두 켜짐이다.
// 켜고 끄는 것은 푸시(채널)만이고 알림 목록에는 늘 남는다. 바꾸기는 준 칸만 덮어쓰는 것이라 메서드가 없다(PushToken과 같다)
data class NotificationSettings(
    val newRecruitment: Boolean = true, // 새 모집 알림
    val stageQuestion: Boolean = true, // 선발 결과 묻기
    // 행사 진행 중 표시(Android 진행 중 알림). 서버는 보내기에 쓰지 않고 앱이 기기마다 같은 값을 쓰게 둔다
    val eventInProgress: Boolean = true,
) {
    // 이 종류를 푸시로 보낼지. 설정이 없는 종류는 늘 보낸다
    fun pushes(type: NotificationType) = when (type) {
        NotificationType.NEW_RECRUITMENT -> newRecruitment
        NotificationType.STAGE_QUESTION -> stageQuestion
        else -> true
    }
}

// 설정 바꾸기: null인 칸은 그대로 둔다
data class NotificationSettingsChange(
    val newRecruitment: Boolean? = null,
    val stageQuestion: Boolean? = null,
    val eventInProgress: Boolean? = null,
)
