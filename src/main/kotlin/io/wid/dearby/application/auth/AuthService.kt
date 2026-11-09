package io.wid.dearby.application.auth

import io.wid.dearby.application.auth.required.ExternalIdentity
import io.wid.dearby.application.auth.required.LoginProvider
import io.wid.dearby.application.auth.required.ProviderCredential
import io.wid.dearby.application.auth.required.ProviderToken
import io.wid.dearby.application.auth.required.TokenService
import io.wid.dearby.application.user.IdentityConflicts
import io.wid.dearby.application.user.UserService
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
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 간편 로그인(docs/api/auth.md)의 순서만 잡는다: 증표 확인 → 외부 계정으로 사용자 찾기(받은 이름·이메일·사진으로 갱신) → 없으면 사용자와 연결 만들기
// → 동시에 처음 로그인해 충돌(IDENTITY_ALREADY_LINKED)이면 다시 찾기 → 제공자 후처리 → 토큰 발급. 연결·해제·탈퇴도 같은 식으로 순서만 잡는다.
// 제공자마다 다른 일은 LoginProviders가 고른 LoginProvider가 한다.
// 이메일로 계정을 합치지 않는다(2026-11-08 사용자 결정): 다른 제공자의 계정은 다른 사용자가 된다.
// 여기에는 @Transactional을 붙이지 않는다. 증표 확인은 제공자 네트워크 호출이라 트랜잭션 밖에서 하고, 바깥 트랜잭션이 있으면 만들기가 거기에 합류해
// 동시 가입의 중복 키 오류 뒤 PostgreSQL이 그 트랜잭션의 다음 쿼리를 거절하므로(current transaction is aborted) 다시 찾기가 실패한다
@Service
class AuthService(
    private val loginProviders: LoginProviders,
    private val userService: UserService,
    private val tokenService: TokenService,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 증표에 넣을 1회용 nonce(10분). nonce를 쓰는 제공자만 발급한다(LoginProvider.issueNonce).
     * @throws InvalidInputException nonce를 쓰지 않는 제공자일 때
     * @throws ServiceUnavailableException 제공자 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     */
    @Throws(InvalidInputException::class, ServiceUnavailableException::class)
    fun issueNonce(provider: IdentityProvider): String = loginProviders[provider].issueNonce()

    /**
     * 연결된 외부 계정이면 그 사용자로(이름·이메일·사진은 받은 값으로 갱신), 처음 보는 외부 계정이면 사용자를 만들어 토큰을 발급한다.
     * @throws AuthenticationFailedException 증표가 틀렸거나(서명·발급자·대상·만료·nonce) nonce·인가 코드가 없거나 만료·이미 쓰였을 때
     * @throws InvalidInputException 증표가 그 제공자의 요청 규칙에 맞지 않을 때(허용하지 않은 redirectUri, 모자란 scope)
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
        val identity = loginProviders.verify(credential)
        val now = now()
        var owner = userService.refreshIdentity(identity, now)
        // 복구 기간이 지난 탈퇴 계정이면 그 계정의 연결을 떼어 내고 새 계정을 만든다(하루 한 번 작업을 기다리지 않는다)
        if (owner != null && owner.expired(now)) {
            detach(owner.id, now)
            owner = null
        }
        val user = owner ?: try {
            userService.createWithIdentity(identity)
        } catch (e: ConflictException) {
            // 같은 외부 계정으로 동시에 처음 로그인했다: 만들기 트랜잭션이 끝난 뒤 먼저 만든 사용자를 찾아 로그인한다
            if (e.code != IdentityConflicts.IDENTITY_ALREADY_LINKED) throw e
            userService.refreshIdentity(identity, now)
                ?: throw AuthenticationFailedException(
                    "로그인하지 못했습니다. 다시 시도해 주세요",
                    "No owner after duplicate ${identity.provider} identity",
                )
        }
        afterSignIn(identity)
        return tokenService.issue(user, identity.provider)
    }

    /**
     * 로그인한 사용자에게 다른 제공자의 계정을 연결한다: 증표 확인(트랜잭션 밖) → 연결(UserService.link, @Transactional).
     * @throws ConflictException 다른 사용자에게 연결된 외부 계정일 때(IDENTITY_ALREADY_LINKED), 같은 제공자의 다른 계정이 이미 있을 때(PROVIDER_ALREADY_LINKED)
     * @throws AuthenticationFailedException 증표가 틀렸거나 nonce·인가 코드가 없거나 만료됐을 때, 계정이 지워졌을 때
     * @throws InvalidInputException 증표가 그 제공자의 요청 규칙에 맞지 않을 때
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
        val identity = loginProviders.verify(credential)
        userService.link(userId, identity)
        afterSignIn(identity)
    }

    /**
     * 연결을 끊는다(끊은 연결은 보관만 하고 30일 뒤 지운다). 탈퇴한 계정은 마지막 연결도 끊는다(복구하지 않기).
     * 제공자가 보관한 토큰은 끊기 전에 꺼내 두고 끊은 뒤 트랜잭션 밖에서 폐기한다(실패해도 해제는 되돌리지 않는다). 해제가 거절되면 폐기하지 않는다.
     * @throws ConflictException 마지막 로그인 수단일 때(LAST_SIGN_IN_METHOD)
     * @throws NotFoundException 그 제공자의 계정이 연결돼 있지 않을 때
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(ConflictException::class, NotFoundException::class, AuthenticationFailedException::class)
    fun unlink(userId: UserId, provider: IdentityProvider) {
        val tokens = providerTokens(userId).filter { it.loginProvider.provider == provider }
        userService.unlink(userId, provider, now())
        revoke(userId, tokens)
    }

    // 탈퇴(2026-11-09 사용자 결정, #22): 계정에 탈퇴 시각을 찍고(30일 동안 복구할 수 있다) refresh token을 지우고 제공자 토큰을 폐기한다.
    // 연결·프로필·프로젝트는 그대로 두고 30일 뒤 하루 한 번 작업이 파기한다. 이미 발급한 access token은 수명(1분)이 지나면 끝난다.
    // 없는 사용자이거나 이미 탈퇴했어도 그대로 끝낸다
    fun withdraw(userId: UserId) {
        val tokens = providerTokens(userId)
        userService.withdraw(userId, now())
        tokenService.revokeAll(userId)
        revoke(userId, tokens)
    }

    // 하루 한 번 작업(#22): 복구 기간이 지났는데 아직 연결이 붙은 탈퇴 계정의 연결을 떼어 낸다. 탈퇴한 뒤 다시 로그인해 받아 둔
    // 제공자 토큰(애플)도 이때 폐기한다
    fun detachExpired(at: OffsetDateTime) {
        val userIds = userService.expiredWithIdentities(at)
        userIds.forEach { detach(it, at) }
        log.info("Retention identities: detached identities of {} users", userIds.size)
    }

    // 그 계정의 연결을 모두 떼어 내고 보관한 제공자 토큰을 폐기한다
    private fun detach(userId: UserId, at: OffsetDateTime) {
        val tokens = providerTokens(userId)
        userService.detachIdentities(userId, at)
        revoke(userId, tokens)
    }

    // 살아 있는 연결마다 보관한 제공자 토큰. 연결을 끊거나 떼어 내면 찾지 못하므로 그 전에 꺼낸다
    private fun providerTokens(userId: UserId): List<StoredProviderToken> = userService.identities(userId).map {
        val loginProvider = loginProviders[it.provider]
        StoredProviderToken(loginProvider, loginProvider.storedToken(it))
    }

    // 트랜잭션 밖에서 폐기한다. 실패해도 해제·탈퇴는 되돌리지 않는다(LoginProvider.revoke가 로그만 남긴다)
    private fun revoke(userId: UserId, tokens: List<StoredProviderToken>) =
        tokens.forEach { it.loginProvider.revoke(userId, it.token) }

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    // 로그인·연결 뒤 제공자의 후처리(LoginProvider.afterSignIn). 가입·연결 트랜잭션과 묶지 않고, 실패해도 로그만 남기고 로그인·연결은 그대로 간다
    @Suppress("TooGenericExceptionCaught") // 후처리가 왜 실패하든 로그인은 막지 않는다
    private fun afterSignIn(identity: ExternalIdentity) {
        try {
            loginProviders[identity.provider].afterSignIn(identity)
        } catch (e: RuntimeException) {
            log.warn("{} after sign-in failed: {}", identity.provider, e.javaClass.simpleName)
        }
    }

    private class StoredProviderToken(val loginProvider: LoginProvider, val token: ProviderToken?)
}
