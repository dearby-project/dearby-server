package io.wid.dearby.adaptor.applink

import org.springframework.boot.context.properties.ConfigurationProperties

// Play Console 앱 목록 설정(application.yaml dearby.google-play). client id·secret 중 하나라도 비어 있으면 그 경로는 503(이 설정이 없어도 기동한다)
@ConfigurationProperties("dearby.google-play")
data class GooglePlayProperties(
    val clientId: String? = null, // 구글 OAuth 웹 애플리케이션 클라이언트의 id. 앱(iOS·Android)의 서버 인가 code도 이 클라이언트로 바꾼다
    val clientSecret: String? = null, // 같은 클라이언트의 secret. 저장소·로그에 넣지 않는다
    // 웹이 보낼 수 있는 redirectUri(쉼표 구분, 글자 그대로 비교): 인가 팝업을 여는 페이지의 origin. 앱은 redirectUri를 보내지 않는다
    val redirectUris: List<String> = emptyList(),
    val tokenUri: String = "https://oauth2.googleapis.com/token", // 인가 code를 토큰으로 바꾸는 곳
    val apiBaseUrl: String = "https://playdeveloperreporting.googleapis.com", // Play Developer Reporting API
) {
    val allowedRedirectUris: Set<String> = redirectUris.map(String::trim).filter(String::isNotEmpty).toSet()

    fun isConfigured(): Boolean = !clientId.isNullOrBlank() && !clientSecret.isNullOrBlank()
}
