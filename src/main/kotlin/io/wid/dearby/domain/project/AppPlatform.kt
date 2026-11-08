package io.wid.dearby.domain.project

// 관련 앱의 플랫폼. 1단계는 링크 종류가 정한다(AppLinkType.appPlatform). DB(project_related_apps.app_platform)·JSON에 이름 그대로 쓴다
enum class AppPlatform {
    IOS,
    ANDROID,
    WEB,
}
