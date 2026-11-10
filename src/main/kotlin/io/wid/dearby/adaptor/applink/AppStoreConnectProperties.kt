package io.wid.dearby.adaptor.applink

import org.springframework.boot.context.properties.ConfigurationProperties

// App Store Connect 앱 목록 설정(dearby.app-store-connect). 사용자가 서명한 JWT로 부르므로 우리 쪽 비밀 값이 없어 주소만 둔다.
// 바꿀 일은 로컬에서 가짜 서버로 확인할 때뿐이다
@ConfigurationProperties("dearby.app-store-connect")
data class AppStoreConnectProperties(val apiBaseUrl: String = "https://api.appstoreconnect.apple.com")
