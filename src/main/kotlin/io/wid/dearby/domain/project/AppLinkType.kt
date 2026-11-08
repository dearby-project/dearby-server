package io.wid.dearby.domain.project

// 관련 앱 링크의 종류. 주소의 호스트로 정하고 종류가 플랫폼을 정한다(2026-11-09 사용자 결정: 플랫폼은 주소에서 정한다).
// 종류마다 다른 처리(주소 모양 확인·공개 정보 조회)는 application/project/required/AppLinkResolver의 구현 하나씩이 맡는다.
// 종류를 더하면 여기에 값 하나, adaptor/applink에 구현 하나, DB check 제약(app_link_type)에 이름 하나를 더한다
enum class AppLinkType(val appPlatform: AppPlatform, private val hosts: List<String>) {
    APP_STORE(AppPlatform.IOS, listOf("apps.apple.com", "itunes.apple.com")),
    GOOGLE_PLAY(AppPlatform.ANDROID, listOf("play.google.com")),

    // 위 호스트가 아닌 주소(웹 서비스)
    WEB(AppPlatform.WEB, emptyList()),
    ;

    companion object {
        fun of(host: String): AppLinkType = entries.firstOrNull { host.lowercase() in it.hosts } ?: WEB
    }
}
