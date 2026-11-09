package io.wid.dearby.domain.notification

// 알림 받을 기기의 플랫폼. DB(push_tokens.platform)·JSON에 이름 그대로 쓴다
enum class DevicePlatform {
    WEB,
    ANDROID,
    IOS,
}
