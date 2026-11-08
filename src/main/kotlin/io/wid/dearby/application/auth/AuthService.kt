package io.wid.dearby.application.auth

import io.wid.dearby.application.auth.required.AppleTokenClient
import io.wid.dearby.application.auth.required.AppleTokenRepository
import io.wid.dearby.application.auth.required.AppleWebFlow
import io.wid.dearby.application.auth.required.IdentityVerifier
import io.wid.dearby.application.auth.required.NonceIssuer
import io.wid.dearby.application.auth.required.TokenService
import io.wid.dearby.application.user.IdentityConflicts
import io.wid.dearby.application.user.LinkFlow
import io.wid.dearby.application.user.UserService
import io.wid.dearby.application.user.required.IdentityProfile
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.IdentityProvider
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.net.URI

// 간편 로그인(docs/api/auth.md)의 순서만 잡는다: 증표 확인 → 외부 계정으로 사용자 찾기 → 없으면 사용자와 연결 만들기
// → 동시에 처음 로그인해 충돌(IDENTITY_ALREADY_LINKED)이면 다시 찾기 → 애플 토큰 저장 → 토큰 발급. 연결·해제·탈퇴도 같은 식으로 순서만 잡는다.
// 이메일로 계정을 합치지 않는다(2026-11-08 사용자 결정): 다른 제공자의 계정은 다른 사용자가 된다.
// 여기에는 @Transactional을 붙이지 않는다. 증표 확인은 제공자 네트워크 호출이라 트랜잭션 밖에서 하고, 바깥 트랜잭션이 있으면 만들기가 거기에 합류해
// 동시 가입의 중복 키 오류 뒤 PostgreSQL이 그 트랜잭션의 다음 쿼리를 거절하므로(current transaction is aborted) 다시 찾기가 실패한다
@Service
class AuthService(
    private val verifiers: Map<IdentityProvider, IdentityVerifier>,
    private val appleWeb: AppleWebFlow,
    private val users: UserService,
    private val linkFlow: LinkFlow,
    private val appleTokens: AppleTokenRepository,
    private val appleTokenClient: AppleTokenClient,
    private val tokens: TokenService,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    init {
        // IdentityVerifierConfig가 만든 Map 빈이 그대로 들어왔는지(키가 빈 이름이 아니라 제공자인지) 기동 로그로 남긴다
        log.info("Identity verifiers: {}", verifiers.keys)
    }

    /**
     * 증표에 넣을 1회용 nonce(구글·애플, 10분). nonce를 쓰는 제공자의 확인 구현이 NonceIssuer도 구현한다.
     * @throws InvalidInputException nonce를 쓰지 않는 제공자(디스코드)일 때
     * @throws ServiceUnavailableException 제공자 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     */
    @Throws(InvalidInputException::class, ServiceUnavailableException::class)
    fun issueNonce(provider: IdentityProvider): String {
        val verifier = verifier(provider)
        if (verifier !is NonceIssuer) throw InvalidInputException("${provider.apiName} 로그인은 nonce를 쓰지 않습니다")
        return verifier.issueNonce()
    }

    /**
     * 연결된 외부 계정이면 그 사용자로, 처음 보는 외부 계정이면 사용자를 만들어 토큰을 발급한다.
     * @throws AuthenticationFailedException 증표가 틀렸거나(서명·발급자·대상·만료·nonce) nonce·인가 코드가 없거나 만료·이미 쓰였을 때
     * @throws InvalidInputException 디스코드 redirectUri가 허용 목록에 없거나 인가 요청의 scope가 모자랄 때
     * @throws ServiceUnavailableException 제공자 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws UpstreamFailedException 제공자(공개키·토큰 교환·사용자 조회)가 응답하지 않거나 예상하지 못한 오류를 냈을 때
     */
    @Throws(
        AuthenticationFailedException::class,
        InvalidInputException::class,
        ServiceUnavailableException::class,
        UpstreamFailedException::class,
    )
    fun signIn(credential: ProviderCredential): TokenPair {
        val identity = verify(credential)
        val user = users.findByIdentity(identity) ?: try {
            users.createWithIdentity(identity)
        } catch (e: ConflictException) {
            // 같은 외부 계정으로 동시에 처음 로그인했다: 만들기 트랜잭션이 끝난 뒤 먼저 만든 사용자를 찾아 로그인한다
            if (e.code != IdentityConflicts.IDENTITY_ALREADY_LINKED) throw e
            users.findByIdentity(identity)
                ?: throw AuthenticationFailedException(
                    "로그인하지 못했습니다. 다시 시도해 주세요",
                    "No owner after duplicate ${identity.provider} identity",
                )
        }
        rememberAppleToken(identity)
        return tokens.issue(user)
    }

    /**
     * 애플 웹 방식(Android): 앱이 만든 verifier의 해시를 받아 두고 애플 인가 주소를 준다.
     * @throws ServiceUnavailableException 애플 설정(APPLE_CLIENT_IDS·Services ID·콜백 주소)이 비어 있을 때(PROVIDER_DISABLED)
     */
    @Throws(ServiceUnavailableException::class)
    fun startAppleWeb(verifierHash: String): String = appleWeb.start(verifierHash)

    // 애플 웹 방식 콜백. 실패도 예외 대신 앱 주소의 error로 알린다(브라우저가 보낸 요청)
    fun completeAppleWeb(callback: AppleWebCallback): URI = appleWeb.complete(callback)

    /**
     * 로그인한 사용자에게 다른 제공자의 계정을 연결한다: 증표 확인(트랜잭션 밖) → 연결(LinkFlow, @Transactional).
     * @throws ConflictException 다른 사용자에게 연결된 외부 계정일 때(IDENTITY_ALREADY_LINKED), 같은 제공자의 다른 계정이 이미 있을 때(PROVIDER_ALREADY_LINKED)
     * @throws AuthenticationFailedException 증표가 틀렸거나 nonce·인가 코드가 없거나 만료됐을 때, 계정이 지워졌을 때
     * @throws InvalidInputException 디스코드 redirectUri가 허용 목록에 없거나 scope가 모자랄 때
     * @throws ServiceUnavailableException 제공자 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws UpstreamFailedException 제공자가 응답하지 않거나 예상하지 못한 오류를 냈을 때
     */
    @Throws(
        ConflictException::class,
        AuthenticationFailedException::class,
        InvalidInputException::class,
        ServiceUnavailableException::class,
        UpstreamFailedException::class,
    )
    fun link(userId: UserId, credential: ProviderCredential) {
        val identity = verify(credential)
        linkFlow.link(userId, identity)
        rememberAppleToken(identity)
    }

    /**
     * 연결을 끊는다. 애플 토큰은 연결과 함께 지워지므로(FK cascade) 끊기 전에 꺼내 두고, 끊은 뒤 트랜잭션 밖에서 폐기한다(실패해도 해제는 되돌리지 않는다).
     * @throws ConflictException 마지막 로그인 수단일 때(LAST_SIGN_IN_METHOD)
     * @throws NotFoundException 그 제공자의 계정이 연결돼 있지 않을 때
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(ConflictException::class, NotFoundException::class, AuthenticationFailedException::class)
    fun unlink(userId: UserId, provider: IdentityProvider) {
        val stored = users.identities(userId).firstOrNull { it.provider == provider }
            ?.let { it to storedProviderToken(it) }
        linkFlow.unlink(userId, provider)
        stored?.let { (profile, token) -> revokeProviderToken(userId, profile, token) }
    }

    // 계정 삭제(탈퇴). 되돌릴 수 없다. 제공자 토큰 폐기를 먼저 시도하고(실패해도 진행) 사용자를 지운다.
    // 역할·외부 로그인 연결·refresh token·애플 토큰은 함께 지워지고, 이미 발급한 access token은 수명(1분)이 지나면 끝난다
    fun deleteAccount(userId: UserId) {
        users.identities(userId).forEach { revokeProviderToken(userId, it, storedProviderToken(it)) }
        users.delete(userId)
    }

    // 제공자로 고르는 곳은 여기 하나다(IdentityVerifierConfig의 Map)
    private fun verifier(provider: IdentityProvider): IdentityVerifier =
        checkNotNull(verifiers[provider]) { "No verifier for $provider" }

    private fun verify(credential: ProviderCredential): ExternalIdentity =
        verifier(credential.provider).verify(credential)

    // 로그인·연결 뒤 애플 토큰을 저장하거나 바꾼다. 가입 트랜잭션과 묶지 않고, 실패해도 로그만 남기고 로그인은 그대로 간다(다음 로그인 때 다시 저장된다)
    @Suppress("TooGenericExceptionCaught") // 저장이 왜 실패하든 로그인은 막지 않는다
    private fun rememberAppleToken(identity: ExternalIdentity) {
        if (identity !is AppleIdentity || identity.refreshToken == null) return
        try {
            appleTokens.save(identity.subject, identity.clientId, identity.refreshToken)
        } catch (e: RuntimeException) {
            log.warn("Apple token not saved: {}", e.javaClass.simpleName)
        }
    }

    // 보관한 제공자 토큰. 보관하는 것은 애플뿐이다(App Store 심사 기준 5.1.1(v))
    private fun storedProviderToken(profile: IdentityProfile): StoredAppleToken? = when (profile.provider) {
        IdentityProvider.APPLE -> appleTokens.find(profile.subject)
        IdentityProvider.GOOGLE, IdentityProvider.DISCORD -> null
    }

    // 토큰이 없거나 폐기가 실패해도 막지 않고 로그에 남긴다
    private fun revokeProviderToken(userId: UserId, profile: IdentityProfile, token: StoredAppleToken?) {
        when (profile.provider) {
            IdentityProvider.APPLE -> {
                val revoked = token != null && appleTokenClient.revoke(token.refreshToken, token.clientId)
                if (!revoked) {
                    log.warn(
                        "Apple token not revoked for user {} (token {})",
                        userId,
                        if (token == null) "missing" else "rejected",
                    )
                }
            }

            IdentityProvider.GOOGLE, IdentityProvider.DISCORD -> {}
        }
    }
}
