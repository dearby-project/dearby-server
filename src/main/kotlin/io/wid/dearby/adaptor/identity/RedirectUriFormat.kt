package io.wid.dearby.adaptor.identity

import java.net.URI
import java.net.URISyntaxException

// 로그인 redirect URI의 형식 검사(docs/api/auth.md "redirect URI 검사"). 서버는 허용 목록과 대조하지 않는다(2026-11-17 사용자 결정):
// 제공자(디스코드·애플)가 포털에 등록된 주소만 인가하고, 코드를 바꿀 때 인가 요청과 같은 redirect_uri를 요구하므로(디스코드는 PKCE도)
// 서버 목록은 같은 검사를 한 번 더 하면서 설정 두 곳(제공자 콘솔, 서버 환경 변수)을 맞춰야 해 장애를 만들었다.
// 여기서는 제공자를 부르기 전에 모양만 본다: https(host 있음, 사용자 정보·조각 없음), allowLoopbackHttp면 이 컴퓨터(localhost·127.0.0.1·[::1])의 http도
fun isWebRedirectUri(value: String, allowLoopbackHttp: Boolean): Boolean {
    val uri = try {
        URI(value)
    } catch (_: URISyntaxException) {
        return false
    }
    if (uri.host.isNullOrEmpty() || uri.rawUserInfo != null || uri.rawFragment != null) return false
    return when (uri.scheme?.lowercase()) {
        "https" -> true
        "http" -> allowLoopbackHttp && uri.host.lowercase() in LOOPBACK_HOSTS
        else -> false
    }
}

private val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "[::1]")
