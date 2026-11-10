package io.wid.dearby.adaptor.sociallink.github

import org.springframework.boot.context.properties.ConfigurationProperties

// GitHub 저장소 가져오기 설정(application.yaml dearby.github-app). GitHub 연결의 OAuth 앱과 다른 GitHub App이다
// (권한: 저장소 Metadata·Issues·Pull requests 읽기. Contents는 없다). 셋 중 하나라도 비어 있으면 가져오기 경로는 503(이 설정이 없어도 기동한다)
@ConfigurationProperties("dearby.github-app")
data class GitHubAppProperties(
    val clientId: String? = null, // GitHub App의 Client ID
    val clientSecret: String? = null, // 같은 앱의 Client secret. 저장소·로그에 넣지 않는다
    // 클라이언트가 보낼 수 있는 redirect_uri(쉼표 구분, 글자 그대로 비교). GitHub App의 Callback URL에도 등록한다
    val redirectUris: List<String> = emptyList(),
    val tokenUri: String = "https://github.com/login/oauth/access_token", // 인가 code를 사용자 토큰으로 바꾸는 곳
    val apiBaseUrl: String = "https://api.github.com",
) {
    val allowedRedirectUris: Set<String> = redirectUris.map(String::trim).filter(String::isNotEmpty).toSet()

    fun isConfigured(): Boolean =
        !clientId.isNullOrBlank() && !clientSecret.isNullOrBlank() && allowedRedirectUris.isNotEmpty()
}
