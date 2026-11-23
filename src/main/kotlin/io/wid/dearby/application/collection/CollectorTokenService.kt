package io.wid.dearby.application.collection

import io.wid.dearby.application.collection.required.CollectorTokenRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.collection.CollectorToken
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

// 수집 배치의 서비스 토큰(docs/api/collection.md "서비스 토큰"). 운영자가 어드민에서 발급하고 값은 그때 한 번만 돌려준다.
// DB에는 SHA-256 해시만 둔다(값이 32바이트 무작위라 느린 해시가 필요 없다). 토큰은 수집 API(/v1/collector/**)에서만 받는다
@Service
class CollectorTokenService(private val tokenRepository: CollectorTokenRepository) {

    // 발급한 토큰과 그 값(이때만 보인다)
    data class Issued(val token: CollectorToken, val value: String)

    /**
     * @throws InvalidInputException 이름이 비었거나 50자를 넘을 때
     */
    @Throws(InvalidInputException::class)
    @Transactional
    fun issue(name: String, by: UserId): Issued {
        val cleaned = name.trim()
        if (cleaned.isEmpty() || cleaned.length > NAME_MAX_LENGTH) throw InvalidInputException("요청 값이 올바르지 않습니다: name")
        val bytes = ByteArray(TOKEN_BYTES).also { random.nextBytes(it) }
        val value = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val token =
            CollectorToken(UUID.randomUUID(), cleaned, hash(value), value.take(HINT_LENGTH), by, now(), null, null)
        tokenRepository.create(token)
        return Issued(token, value)
    }

    @Transactional(readOnly = true)
    fun list(): List<CollectorToken> = tokenRepository.findAll()

    /**
     * @throws NotFoundException 없거나 이미 거둔 토큰일 때
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun revoke(id: UUID) {
        if (!tokenRepository.revoke(id, now())) {
            throw NotFoundException("토큰을 찾을 수 없습니다", "Collector token not found: $id")
        }
    }

    /**
     * 수집 API를 부른 토큰. 마지막으로 쓴 시각은 몇 분에 한 번만 고친다.
     * @throws AuthenticationFailedException 없거나 틀리거나 거둔 토큰일 때
     */
    @Throws(AuthenticationFailedException::class)
    @Transactional
    fun authenticate(value: String?): CollectorToken {
        if (value.isNullOrBlank() || !value.startsWith(PREFIX)) throw unauthenticated()
        val token = tokenRepository.findActiveByHash(hash(value.trim())) ?: throw unauthenticated()
        val now = now()
        if (token.lastUsedAt == null ||
            token.lastUsedAt.isBefore(now.minus(TOUCH_INTERVAL))
        ) {
            tokenRepository.touch(token.id, now)
        }
        return token
    }

    private fun unauthenticated() = AuthenticationFailedException("수집 토큰이 필요합니다")

    private fun hash(value: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private val random = SecureRandom()

    private companion object {
        const val PREFIX = "dct_"
        const val TOKEN_BYTES = 32
        const val HINT_LENGTH = 8
        const val NAME_MAX_LENGTH = 50
        val TOUCH_INTERVAL: Duration = Duration.ofMinutes(5)
    }
}
