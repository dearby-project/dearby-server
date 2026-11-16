package io.wid.dearby.adaptor.security

import com.nimbusds.jose.jwk.RSAKey
import io.wid.dearby.application.calendar.required.CalendarFeedTokens
import io.wid.dearby.domain.calendar.CalendarFeedId
import org.springframework.stereotype.Component
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// 캘린더 구독 주소의 토큰(docs/api/calendar-feed.md "구독 주소", #105): HMAC-SHA256(키, 주소 id)를 base64url로 적은 43자(256비트).
// HmacItemKeyHasher처럼 새 환경 변수를 두지 않고 서버만 가진 access token 서명 키(JWT_KEY_PATH의 RSA 개인키)에서 용도 문자열로
// HMAC 키를 갈라 쓴다. 주소 id가 무작위(UUID v4)이고 키가 서버에만 있어 토큰을 추측할 수 없다.
// 서명 키를 바꾸면 그 전에 나간 주소는 모두 맞지 않게 된다(회원이 주소를 다시 보면 새 주소가 보인다)
@Component
class HmacCalendarFeedTokens(rsaKey: RSAKey) : CalendarFeedTokens {

    private val key: ByteArray = hmac(rsaKey.toRSAPrivateKey().encoded, PURPOSE.toByteArray())

    override fun tokenOf(calendarFeedId: CalendarFeedId): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(key, calendarFeedId.toString().toByteArray()))

    private fun hmac(key: ByteArray, message: ByteArray): ByteArray =
        Mac.getInstance(ALGORITHM).apply { init(SecretKeySpec(key, ALGORITHM)) }.doFinal(message)

    private companion object {
        const val ALGORITHM = "HmacSHA256"
        const val PURPOSE = "dearby.calendar-feeds.token.v1"
    }
}
