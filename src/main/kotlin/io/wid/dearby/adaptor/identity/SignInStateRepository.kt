package io.wid.dearby.adaptor.identity

import io.wid.dearby.adaptor.persistence.jooq.tables.references.SIGN_IN_STATES
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.user.IdentityProvider
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID

// 외부 로그인 중간 상태(sign_in_states). NONCE: 서버가 발급한 nonce(애플 웹 방식이면 앱이 보낸 verifier 해시도),
// CALLBACK: 애플 웹 방식 콜백에서 확인한 계정
enum class SignInStep { NONCE, CALLBACK }

// 단계마다 쓰는 칸만 채운다. subject부터는 CALLBACK에서 확인한 계정이다(clientId는 토큰을 받은 앱, refreshToken은 바꿔 받은 제공자 토큰).
// 표의 칸을 그대로 담아 여러 제공자가 함께 쓰는 이 패키지가 특정 제공자의 계정 타입을 참조하지 않게 한다
data class SignInState(
    val provider: IdentityProvider,
    val nonce: String? = null,
    val verifierHash: String? = null,
    val subject: String? = null,
    val email: String? = null,
    val displayName: String? = null,
    val clientId: String? = null,
    val refreshToken: String? = null,
)

// 서버가 발급하는 1회용 값: 256비트 난수의 base64url(패딩 없음, 43자)
fun newNonce(): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(NONCE_BYTES).also(random::nextBytes))

private const val NONCE_BYTES = 32 // 256비트
private val random = SecureRandom()

// 한 번만 꺼낼 수 있는 외부 로그인(애플·구글) 중간 상태. 10분 동안 유효하고, 쓰지 않고 만료된 상태는 다음 발급 때 지운다
@Repository
class SignInStateRepository(private val dslContext: DSLContext) {

    // id를 주면 그 id로 저장한다(nonce처럼 호출자가 id를 정할 때). 없으면 무작위 UUID
    fun issue(step: SignInStep, state: SignInState, id: UUID = UUID.randomUUID()): UUID {
        val now = now()
        dslContext.deleteFrom(SIGN_IN_STATES).where(SIGN_IN_STATES.EXPIRES_AT.le(now)).execute()
        dslContext.insertInto(SIGN_IN_STATES)
            .set(SIGN_IN_STATES.ID, id)
            .set(SIGN_IN_STATES.PROVIDER, state.provider.name)
            .set(SIGN_IN_STATES.STEP, step.name)
            .set(SIGN_IN_STATES.NONCE, state.nonce)
            .set(SIGN_IN_STATES.VERIFIER_HASH, state.verifierHash)
            .set(SIGN_IN_STATES.SUBJECT, state.subject)
            .set(SIGN_IN_STATES.EMAIL, state.email)
            .set(SIGN_IN_STATES.DISPLAY_NAME, state.displayName)
            .set(SIGN_IN_STATES.CLIENT_ID, state.clientId)
            .set(SIGN_IN_STATES.REFRESH_TOKEN, state.refreshToken)
            .set(SIGN_IN_STATES.EXPIRES_AT, now.plus(TTL))
            .execute()
        return id
    }

    // 증표에 그대로 넣을 nonce를 발급한다. 응답이 nonce뿐이라 상태 id는 nonce에서 정해지는 UUID로 둔다(nonce는 256비트 난수라 추측할 수 없다)
    fun issueNonce(provider: IdentityProvider): String {
        val nonce = newNonce()
        issue(SignInStep.NONCE, SignInState(provider, nonce = nonce), nonceStateId(provider, nonce))
        return nonce
    }

    /**
     * issueNonce로 발급한 nonce를 소비한다. 한 번만 쓸 수 있고, 클라이언트는 받은 nonce를 해시하지 않고 그대로 보낸다.
     * @throws AuthenticationFailedException nonce가 없거나 만료됐거나 이미 쓰였을 때
     */
    @Throws(AuthenticationFailedException::class)
    fun consumeNonce(provider: IdentityProvider, nonce: String) {
        val issued = consume(nonceStateId(provider, nonce), SignInStep.NONCE, provider)
            ?.takeIf { it.verifierHash == null }?.nonce
        if (issued == null || !MessageDigest.isEqual(issued.toByteArray(), nonce.toByteArray())) {
            throw AuthenticationFailedException("nonce가 없거나 만료되었습니다")
        }
    }

    // 유효하면 지우고 돌려준다. 조건부 delete라 같은 id로 동시에 요청해도 한 번만 성공한다. 단계나 제공자가 다른 상태는 돌려주지 않는다
    fun consume(id: UUID, step: SignInStep, provider: IdentityProvider): SignInState? =
        dslContext.deleteFrom(SIGN_IN_STATES)
            .where(
                SIGN_IN_STATES.ID.eq(id),
                SIGN_IN_STATES.STEP.eq(step.name),
                SIGN_IN_STATES.PROVIDER.eq(provider.name),
                SIGN_IN_STATES.EXPIRES_AT.gt(now()),
            )
            .returning()
            .fetchOne()
            ?.let {
                SignInState(
                    provider = provider,
                    nonce = it.nonce,
                    verifierHash = it.verifierHash,
                    subject = it.subject,
                    email = it.email,
                    displayName = it.displayName,
                    clientId = it.clientId,
                    refreshToken = it.refreshToken,
                )
            }

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private companion object {
        val TTL: Duration = Duration.ofMinutes(10)

        fun nonceStateId(provider: IdentityProvider, nonce: String): UUID =
            UUID.nameUUIDFromBytes("dearby/${provider.apiName}/nonce/$nonce".toByteArray())
    }
}
