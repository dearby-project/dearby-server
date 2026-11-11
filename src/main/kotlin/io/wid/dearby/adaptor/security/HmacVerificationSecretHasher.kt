package io.wid.dearby.adaptor.security

import com.nimbusds.jose.jwk.RSAKey
import io.wid.dearby.application.emailverification.required.VerificationSecretHasher
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.emailverification.EmailVerificationId
import org.springframework.stereotype.Component
import java.util.HexFormat
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// 이메일 인증 코드·링크 토큰의 해시(#163). HmacItemKeyHasher와 같이 새 환경 변수를 두지 않고 access token 서명 키(JWT_KEY_PATH의
// RSA 개인키)에서 용도 문자열로 HMAC 키를 갈라 쓴다. 키는 DB에 없으므로 DB만 새어서는 6자리 코드를 맞춰 볼 수 없다.
// 서명 키를 바꾸면 그 전 요청(10분짜리)은 모두 맞지 않게 되어 다시 받으면 된다
@Component
class HmacVerificationSecretHasher(rsaKey: RSAKey) : VerificationSecretHasher {

    private val key: ByteArray = hmac(rsaKey.toRSAPrivateKey().encoded, PURPOSE.toByteArray())

    override fun codeHash(emailVerificationId: EmailVerificationId, userId: UserId, code: String): String =
        hex("code|$emailVerificationId|$userId|$code")

    override fun tokenHash(token: String): String = hex("token|$token")

    private fun hex(message: String): String = HexFormat.of().formatHex(hmac(key, message.toByteArray()))

    private fun hmac(key: ByteArray, message: ByteArray): ByteArray =
        Mac.getInstance(ALGORITHM).apply { init(SecretKeySpec(key, ALGORITHM)) }.doFinal(message)

    private companion object {
        const val ALGORITHM = "HmacSHA256"
        const val PURPOSE = "dearby.email-verification.v1"
    }
}
