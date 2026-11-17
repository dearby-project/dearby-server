package io.wid.dearby.adaptor.identity.discord

import org.springframework.boot.context.properties.ConfigurationProperties

// 디스코드 로그인 설정(application.yaml dearby.discord). client id·secret 중 하나라도 비어 있으면 디스코드 로그인 경로는 503(이 설정이 없어도 기동한다)
@ConfigurationProperties("dearby.discord")
data class DiscordProperties(
    val clientId: String? = null, // 개발자 포털 앱의 Client ID(Application ID). id_token의 aud
    val clientSecret: String? = null, // 같은 앱의 Client Secret. 저장소·로그에 넣지 않는다
    val apiBaseUrl: String = "https://discord.com/api/v10", // 토큰 교환(/oauth2/token)·사용자 조회(/users/@me)
    val jwkSetUri: String = "https://discord.com/api/oauth2/keys", // id_token 서명 공개키(OIDC 설정 문서의 jwks_uri)
) {
    fun isConfigured(): Boolean = !clientId.isNullOrBlank() && !clientSecret.isNullOrBlank()
}
