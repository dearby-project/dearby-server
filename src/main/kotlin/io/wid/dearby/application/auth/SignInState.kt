package io.wid.dearby.application.auth

import io.wid.dearby.domain.user.IdentityProvider
import java.security.SecureRandom
import java.util.Base64

// 외부 로그인 중간 상태(SignInStateRepository). NONCE: 서버가 발급한 nonce(애플 웹 방식이면 앱이 보낸 verifier 해시도),
// CALLBACK: 애플 웹 방식 콜백에서 확인한 애플 계정
enum class SignInStep { NONCE, CALLBACK }

// 단계마다 쓰는 값만 채운다
data class SignInState(
    val provider: IdentityProvider,
    val nonce: String? = null,
    val verifierHash: String? = null,
    val identity: AppleIdentity? = null,
)

// 서버가 발급하는 1회용 값: 256비트 난수의 base64url(패딩 없음, 43자)
fun newNonce(): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(NONCE_BYTES).also(random::nextBytes))

private const val NONCE_BYTES = 32 // 256비트
private val random = SecureRandom()
