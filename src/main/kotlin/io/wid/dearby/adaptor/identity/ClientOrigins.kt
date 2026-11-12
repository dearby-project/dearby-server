package io.wid.dearby.adaptor.identity

import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.net.URISyntaxException

// 웹·어드민 주소(application.yaml dearby.origins, WEB_ORIGIN·ADMIN_ORIGIN). 로그인 redirect URI 허용 목록의 기본값을 이 주소로 만든다
// (docs/api/auth.md "redirect URI 허용 목록", 2026-11-12 사용자 결정). 빈 주소는 빼고, 끝의 /는 떼어 브라우저 location.origin과 같은 모양으로 둔다.
// origin 모양이 아니면 그 값만 빼고 WARN을 남긴다(뺀 결과는 기동 로그의 허용 목록에 보인다). 운영 배포(scripts/deploy-prod.sh)에
// 되돌리기가 없어서, 허용 목록에만 쓰는 값의 오타 하나로 API 전체가 내려가지 않게 기동은 계속한다(2026-11-12 결정)
@ConfigurationProperties("dearby.origins")
data class ClientOrigins(val web: String? = null, val admin: String? = null) {
    private val all: List<String> = listOfNotNull(origin("WEB_ORIGIN", web), origin("ADMIN_ORIGIN", admin))

    // 허용 목록 = 웹·어드민 주소마다 path를 붙인 주소 + others(앱 고정 주소, 환경 변수로 더한 주소). 비교는 글자 그대로 한다
    fun redirectUris(path: String, others: List<String>): Set<String> =
        (all.map { it + path } + others.map(String::trim)).filter(String::isNotEmpty).toSet()

    private companion object {
        val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "[::1]")
        val log = LoggerFactory.getLogger(ClientOrigins::class.java)

        // scheme://host[:port]만 받는다: 경로·쿼리·조각·사용자 정보가 없고, https이거나 이 컴퓨터(localhost·127.0.0.1·[::1])의 http
        fun origin(name: String, value: String?): String? {
            val origin = value?.trim()?.trimEnd('/')?.ifEmpty { null } ?: return null
            val uri = try {
                URI(origin)
            } catch (_: URISyntaxException) {
                null
            }
            val valid = uri != null && uri.host != null && uri.rawPath.isNullOrEmpty() &&
                uri.rawQuery == null && uri.rawFragment == null && uri.rawUserInfo == null &&
                (uri.scheme == "https" || (uri.scheme == "http" && uri.host in LOOPBACK_HOSTS))
            if (valid) return origin
            log.warn(
                "{} 값이 origin 모양이 아니라 허용 목록에서 뺍니다: {} " +
                    "(https://host[:port], 이 컴퓨터만 http, 경로·쿼리 없이. 예: https://dearby.wid.io.kr)",
                name,
                origin,
            )
            return null
        }
    }
}
