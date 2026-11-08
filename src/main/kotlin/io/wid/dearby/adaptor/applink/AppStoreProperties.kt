package io.wid.dearby.adaptor.applink

import org.springframework.boot.context.properties.ConfigurationProperties

// App Store 공개 조회 설정(dearby.app-store). 인증이 없어 주소만 둔다. 바꿀 일은 로컬에서 실패 응답을 확인할 때뿐이다
@ConfigurationProperties("dearby.app-store")
data class AppStoreProperties(val lookupUrl: String = "https://itunes.apple.com/lookup")
