package io.wid.dearby.adaptor.identity.apple

import org.springframework.boot.context.properties.ConfigurationProperties

// 애플 로그인 설정(application.yaml dearby.apple). clientIds가 비어 있으면 애플 로그인 경로는 503(이 설정이 없어도 기동한다)
@ConfigurationProperties("dearby.apple")
data class AppleProperties(
    val clientIds: List<String> = emptyList(), // identity token의 aud로 받을 값: iOS 번들 ID, 웹 방식·Apple JS용 Services ID
    val servicesId: String? = null, // 웹 방식(Android) 인가 요청의 client_id. callbackUrl과 함께 있어야 웹 방식을 쓴다
    val callbackUrl: String? = null, // Services ID에 등록한 Return URL(이 서버의 POST /v1/auth/apple-web/callback)
    // Apple JS(웹)가 인가 요청에 넣는 redirectURI로 받을 값(쉼표 구분, 글자 그대로 비교). Services ID의 Return URL에도 등록한다(#44)
    val redirectUris: List<String> = emptyList(),
    val appRedirectUri: String = "dearby://auth/apple", // 콜백이 결과 code 또는 error를 붙여 앱으로 돌려보내는 주소
    val jwkSetUri: String = "https://appleid.apple.com/auth/keys",
    val apiBaseUrl: String = "https://appleid.apple.com", // 토큰 받기(/auth/token)·폐기(/auth/revoke)
    // 애플 토큰 받기·폐기의 client secret 서명. 하나라도 없거나 키 파일을 읽지 못하면 토큰을 받지도 폐기하지도 않는다(로그인은 된다)
    val teamId: String? = null,
    val keyId: String? = null,
    val privateKeyPath: String? = null, // Sign in with Apple 키(.p8, PKCS#8 PEM) 파일 경로. 저장소에 넣지 않는다
) {
    val allowedClientIds: List<String> = clientIds.map(String::trim).filter(String::isNotEmpty)
    val allowedRedirectUris: Set<String> = redirectUris.map(String::trim).filter(String::isNotEmpty).toSet()
}
