package io.wid.dearby.adaptor.identity

import org.springframework.boot.context.properties.ConfigurationProperties

// 웹·어드민 주소(application.yaml dearby.origins, WEB_ORIGIN·ADMIN_ORIGIN). 로그인 redirect URI 허용 목록의 기본값을 이 주소로 만든다
// (docs/api/auth.md "redirect URI 허용 목록", 2026-11-12 사용자 결정). 빈 주소는 빼고, 끝의 /는 떼어 브라우저 location.origin과 같은 모양으로 둔다
@ConfigurationProperties("dearby.origins")
data class ClientOrigins(val web: String? = null, val admin: String? = null) {
    private val all: List<String> = listOfNotNull(web, admin).map { it.trim().trimEnd('/') }.filter(String::isNotEmpty)

    // 허용 목록 = 웹·어드민 주소마다 path를 붙인 주소 + others(앱 고정 주소, 환경 변수로 더한 주소). 비교는 글자 그대로 한다
    fun redirectUris(path: String, others: List<String>): Set<String> =
        (all.map { it + path } + others.map(String::trim)).filter(String::isNotEmpty).toSet()
}
