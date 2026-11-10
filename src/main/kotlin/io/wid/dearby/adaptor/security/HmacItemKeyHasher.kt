package io.wid.dearby.adaptor.security

import com.nimbusds.jose.jwk.RSAKey
import io.wid.dearby.application.verification.required.ItemKeyHasher
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.verification.VerifiedSource
import org.springframework.stereotype.Component
import java.util.HexFormat
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// 확인 기록 항목 키의 해시(#82). 새 환경 변수를 두지 않고 서버만 가진 access token 서명 키(JWT_KEY_PATH의 RSA 개인키)에서
// 용도 문자열로 HMAC 키를 갈라 쓴다: HMAC-SHA256(개인키 DER, 용도). 서명 키를 바꾸면 그 전 기록은 모두 맞지 않게 된다
// (기록은 7일만 두므로 다시 목록을 받으면 된다)
@Component
class HmacItemKeyHasher(rsaKey: RSAKey) : ItemKeyHasher {

    private val key = SecretKeySpec(hmac(rsaKey.toRSAPrivateKey().encoded, PURPOSE.toByteArray()), ALGORITHM)

    override fun hash(userId: UserId, verifiedSource: VerifiedSource, itemKey: String): String =
        HexFormat.of().formatHex(hmac(key.encoded, "$userId|${verifiedSource.name}|$itemKey".toByteArray()))

    private fun hmac(key: ByteArray, message: ByteArray): ByteArray =
        Mac.getInstance(ALGORITHM).apply { init(SecretKeySpec(key, ALGORITHM)) }.doFinal(message)

    private companion object {
        const val ALGORITHM = "HmacSHA256"
        const val PURPOSE = "dearby.verified-items.item-key.v1"
    }
}
