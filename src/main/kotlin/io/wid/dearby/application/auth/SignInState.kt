package io.wid.dearby.application.auth

import io.wid.dearby.domain.user.IdentityProvider
import java.security.SecureRandom
import java.util.*

// 외부 로그인 중간 상태(SignInStateRepository). NONCE: 서버가 발급한 nonce
enum class SignInStep { NONCE }

// 단계마다 쓰는 값만 채운다
data class SignInState(
    val provider: IdentityProvider,
    val nonce: String? = null,
)

// 서버가 발급하는 1회용 값: 256비트 난수의 base64url(패딩 없음, 43자)
fun newNonce(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

private val random = SecureRandom()
