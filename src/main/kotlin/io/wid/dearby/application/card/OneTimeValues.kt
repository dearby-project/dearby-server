package io.wid.dearby.application.card

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.HexFormat

// 한 번 내주고 해시로만 남기는 값(교환 코드, 게스트 세션 값, 이관 코드). 값은 SecureRandom 256비트를 base64url로 적은 43자이고
// 서버에는 SHA-256 해시(hex 64자)만 둔다. 로그에 남기지 않는다
internal object OneTimeValues {
    private const val BYTES = 32
    const val MAX_LENGTH = 200 // 이보다 긴 값은 해시하지 않고 모르는 값으로 본다

    private val secureRandom = SecureRandom()

    fun new(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(BYTES).also(secureRandom::nextBytes))

    fun hash(value: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8)))

    // 해시해 볼 만한 값인지(비지 않았고 너무 길지 않다)
    fun plausible(value: String?): String? = value?.takeIf { it.length in 1..MAX_LENGTH }
}
