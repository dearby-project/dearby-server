package io.wid.dearby.adaptor.identity.apple

import io.wid.dearby.adaptor.identity.ClientOrigins
import io.wid.dearby.adaptor.identity.SignInState
import io.wid.dearby.adaptor.identity.SignInStateRepository
import io.wid.dearby.adaptor.identity.SignInStep
import io.wid.dearby.adaptor.identity.claimValidator
import io.wid.dearby.adaptor.identity.cleanDisplayName
import io.wid.dearby.adaptor.identity.decodeIdToken
import io.wid.dearby.adaptor.identity.idTokenDecoder
import io.wid.dearby.adaptor.identity.newNonce
import io.wid.dearby.adaptor.identity.requireNonce
import io.wid.dearby.adaptor.identity.requireSubject
import io.wid.dearby.application.auth.required.ExternalIdentity
import io.wid.dearby.application.auth.required.LoginProvider
import io.wid.dearby.application.auth.required.ProviderCredential
import io.wid.dearby.application.auth.required.ProviderToken
import io.wid.dearby.application.user.required.IdentityField
import io.wid.dearby.application.user.required.IdentityProfile
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.IdentityProvider
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.security.oauth2.jwt.JwtClaimNames
import org.springframework.stereotype.Component
import org.springframework.web.util.UriComponentsBuilder
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

// 애플 로그인(docs/api/auth.md "애플"). iOS·웹(Apple JS)은 identity token을 보내고(AppleIdTokenCredential),
// Android는 웹 방식(Services ID, 서버 콜백)을 거친 1회용 결과를 보낸다(AppleWebCredential). 웹 방식의 시작·콜백도 여기서 한다(AppleWebController).
// identity token: 애플 공개키 서명, iss https://appleid.apple.com, aud(APPLE_CLIENT_IDS 중 하나), 만료, nonce(서버가 발급, 1회용 10분).
// authorization code는 .p8 키로 애플 refresh token으로 바꿔 AppleIdentity에 담고, 로그인·연결 뒤 보관했다가 연결 해제·계정 삭제 때 폐기한다
// (App Store 심사 기준 5.1.1(v))
@Component
@EnableConfigurationProperties(AppleProperties::class, ClientOrigins::class)
class AppleLoginProvider(
    private val appleProperties: AppleProperties,
    clientOrigins: ClientOrigins,
    private val signInStateRepository: SignInStateRepository,
    private val appleTokenClient: AppleTokenClient,
    private val appleTokenRepository: AppleTokenRepository,
    clientHttpRequestFactory: ClientHttpRequestFactory,
) : LoginProvider {

    override val provider = IdentityProvider.APPLE

    private val log = LoggerFactory.getLogger(javaClass)

    // Apple JS(웹)의 redirectURI로 받을 값(docs/api/auth.md "redirect URI 허용 목록"): 웹·어드민 주소 + /(끝 / 포함), APPLE_REDIRECT_URIS.
    // 기동할 때 한 번 남긴다
    private val allowedRedirectUris = clientOrigins.redirectUris("/", appleProperties.redirectUris)
        .also { log.info("Apple redirect URIs: {}", it) }

    private val json = JsonMapper.builder().build()
    private val decoder = idTokenDecoder(
        appleProperties.jwkSetUri,
        clientHttpRequestFactory,
        claimValidator(JwtClaimNames.ISS) { it.getClaimAsString(JwtClaimNames.ISS) == ISSUER },
        claimValidator(JwtClaimNames.AUD) { jwt ->
            jwt.audience.orEmpty().any { it in appleProperties.allowedClientIds }
        },
    )

    // 앱(iOS)·웹이 애플 인가 요청에 그대로 넣을 nonce
    override fun issueNonce(): String {
        requireConfigured()
        return signInStateRepository.issueNonce(provider)
    }

    override fun verify(credential: ProviderCredential): AppleIdentity {
        check(credential is AppleCredential) { "Not an Apple credential: ${credential.provider}" }
        requireConfigured()
        return when (credential) {
            is AppleIdTokenCredential -> verifyIdToken(credential)
            is AppleWebCredential -> verifyWebResult(credential)
        }
    }

    // 로그인·연결 뒤 애플 토큰을 저장하거나 바꾼다. 실패해도 다음 로그인 때 다시 저장된다
    override fun afterSignIn(identity: ExternalIdentity) {
        check(identity is AppleIdentity) { "Not an Apple identity: ${identity.provider}" }
        val refreshToken = identity.refreshToken ?: return
        appleTokenRepository.save(identity.subject, identity.clientId, refreshToken)
    }

    override fun storedToken(identity: IdentityProfile): StoredAppleToken? = appleTokenRepository.find(identity.subject)

    // 토큰이 없거나 폐기가 실패해도 막지 않고 로그에 남긴다. 보관한 행은 폐기 결과와 관계없이 지운다(연결은 이미 끊었거나 떼어 냈다, #22)
    override fun revoke(userId: UserId, token: ProviderToken?) {
        val stored = token as StoredAppleToken?
        val revoked = stored != null && appleTokenClient.revoke(stored.refreshToken, stored.clientId)
        stored?.let { appleTokenRepository.delete(it.identityId) }
        if (!revoked) {
            log.warn(
                "Apple token not revoked for user {} (token {})",
                userId,
                if (stored == null) "missing" else "rejected",
            )
        }
    }

    // 웹 방식(Android): 앱이 만든 verifier의 SHA-256(base64url)을 받아 두고 애플 인가 주소를 준다. 콜백 결과는 그 verifier를 가진 앱만 바꿔 갈 수 있다.
    // Services ID·콜백 주소가 없으면 503 PROVIDER_DISABLED
    fun startWeb(verifierHash: String): String {
        requireConfigured()
        val servicesId = appleProperties.servicesId?.takeIf { it.isNotBlank() }
            ?: throw LoginProvider.disabled(NAME, "dearby.apple.services-id(APPLE_SERVICES_ID) missing")
        val callbackUrl = appleProperties.callbackUrl?.takeIf { it.isNotBlank() }
            ?: throw LoginProvider.disabled(NAME, "dearby.apple.callback-url(APPLE_CALLBACK_URL) missing")
        val nonce = newNonce()
        val state = signInStateRepository.issue(
            SignInStep.NONCE,
            SignInState(provider, nonce = nonce, verifierHash = verifierHash),
        )
        return UriComponentsBuilder.fromUriString(AUTHORIZE_URL)
            .queryParam("client_id", servicesId)
            .queryParam("redirect_uri", callbackUrl)
            .queryParam("response_type", "code id_token")
            // 이름·이메일을 요청하면 애플은 form_post만 허용한다
            .queryParam("response_mode", "form_post")
            .queryParam("scope", "name email")
            .queryParam("state", state)
            .queryParam("nonce", nonce)
            .encode().build().toUriString()
    }

    // 애플이 form_post로 돌려준 결과를 확인하고 앱으로 돌려보낼 주소를 만든다. 성공이면 1회용 code, 아니면 error(cancelled·failed).
    // 토큰은 주소에 싣지 않는다. 브라우저가 보낸 요청이라 실패도 예외 대신 앱 주소로 알린다
    fun completeWeb(form: AppleCallbackForm): URI {
        val state = form.state
        val idToken = form.idToken
        if (form.error != null || state == null || idToken == null) {
            return appRedirect("error", if (form.error == "user_cancelled_authorize") "cancelled" else "failed")
        }
        return try {
            requireConfigured()
            val started = signInStateRepository.consume(UUID.fromString(state), SignInStep.NONCE, provider)
                ?.takeIf { it.verifierHash != null }
                ?: throw AuthenticationFailedException("로그인 요청이 없거나 만료되었습니다")
            val identity = withAppleToken(
                decode(idToken, started.nonce!!).copy(displayName = cleanDisplayName(nameFrom(form.user))),
                form.code,
            )
            val code = signInStateRepository.issue(SignInStep.CALLBACK, callbackState(started.verifierHash, identity))
            appRedirect("code", code.toString())
        } catch (e: AuthenticationFailedException) {
            callbackFailed(e)
        } catch (e: ServiceUnavailableException) {
            callbackFailed(e)
        } catch (e: UpstreamFailedException) {
            callbackFailed(e)
        } catch (e: IllegalArgumentException) {
            callbackFailed(e) // state가 UUID가 아니다
        }
    }

    // nonce는 한 번만 쓴다. 클라이언트는 받은 nonce를 해시하지 않고 그대로 인가 요청에 넣는다
    // 허용하지 않은 redirectUri는 nonce를 쓰기 전에 400으로 막는다(애플을 부르지 않고, 같은 nonce로 다시 보낼 수 있다)
    private fun verifyIdToken(credential: AppleIdTokenCredential): AppleIdentity {
        val redirectUri = credential.redirectUri
        if (redirectUri != null && redirectUri !in allowedRedirectUris) {
            throw InvalidInputException("허용하지 않은 redirectUri입니다", "Apple redirectUri not in allowed list")
        }
        signInStateRepository.consumeNonce(provider, credential.nonce)
        return withAppleToken(
            decode(credential.idToken, credential.nonce).copy(displayName = cleanDisplayName(credential.displayName)),
            credential.code,
            redirectUri,
        )
    }

    // 웹 방식의 마지막 단계: 콜백이 저장한 결과를 verifier로 꺼낸다. 실패하면 처음부터 다시
    private fun verifyWebResult(credential: AppleWebCredential): AppleIdentity {
        val callback = signInStateRepository.consume(credential.code, SignInStep.CALLBACK, provider)
            ?: throw AuthenticationFailedException("로그인 결과가 없거나 만료되었습니다")
        if (!MessageDigest.isEqual(sha256(credential.verifier).toByteArray(), callback.verifierHash!!.toByteArray())) {
            throw AuthenticationFailedException("로그인 결과를 확인하지 못했습니다")
        }
        return AppleIdentity(
            checkNotNull(callback.subject),
            callback.email,
            callback.displayName,
            checkNotNull(callback.clientId),
            callback.refreshToken,
        )
    }

    // identity token을 확인해 애플 계정(sub, email, 토큰을 받은 앱)을 만든다. 애플 토큰을 받고 폐기할 때 같은 client_id를 쓴다
    private fun decode(idToken: String, nonce: String): AppleIdentity {
        val jwt = decoder.decodeIdToken(idToken, NAME)
        jwt.requireNonce(nonce, NAME)
        val clientId = jwt.audience.orEmpty().firstOrNull { it in appleProperties.allowedClientIds }
            ?: throw AuthenticationFailedException("$NAME 로그인을 확인하지 못했습니다", "Apple token aud not allowed")
        return AppleIdentity(
            jwt.requireSubject(NAME),
            jwt.getClaimAsString("email")?.takeIf { it.isNotBlank() },
            null,
            clientId,
            null,
        )
    }

    // authorization code를 애플 refresh token으로 바꿔 둔다. 키가 없거나 교환이 실패해도 로그인은 막지 않는다
    private fun withAppleToken(
        identity: AppleIdentity,
        authorizationCode: String?,
        redirectUri: String? = null,
    ): AppleIdentity {
        val code = authorizationCode?.takeIf { it.isNotBlank() } ?: return identity
        return identity.copy(refreshToken = appleTokenClient.refreshToken(code, identity.clientId, redirectUri))
    }

    // 웹 방식 콜백에서 확인한 계정을 앱이 verifier로 바꿔 갈 때까지 둔다
    private fun callbackState(verifierHash: String?, identity: AppleIdentity) = SignInState(
        provider,
        verifierHash = verifierHash,
        subject = identity.subject,
        email = identity.email,
        displayName = identity.displayName,
        clientId = identity.clientId,
        refreshToken = identity.refreshToken,
    )

    // 첫 인가 때만 오는 user = {"name":{"firstName","lastName"},"email"}. 한글 이름은 성+이름을 붙여 쓴다
    private fun nameFrom(user: String?): String? {
        val name = user?.let { runCatching { json.readTree(it).path("name") }.getOrNull() } ?: return null
        val first = name.path("firstName").asString("").trim()
        val last = name.path("lastName").asString("").trim()
        if (first.isEmpty() && last.isEmpty()) return null
        return if ((first + last).any { it in '가'..'힣' }) {
            last + first
        } else {
            listOf(first, last).filter { it.isNotEmpty() }.joinToString(" ")
        }
    }

    private fun appRedirect(name: String, value: String): URI =
        UriComponentsBuilder.fromUriString(appleProperties.appRedirectUri).queryParam(name, value).build().toUri()

    private fun callbackFailed(e: RuntimeException): URI {
        log.info("Apple callback rejected: {}", e.message)
        return appRedirect("error", "failed")
    }

    private fun requireConfigured() {
        if (appleProperties.allowedClientIds.isEmpty()) {
            throw LoginProvider.disabled(NAME, "dearby.apple.client-ids(APPLE_CLIENT_IDS) missing")
        }
    }

    private companion object {
        const val NAME = "애플"
        const val ISSUER = "https://appleid.apple.com"
        const val AUTHORIZE_URL = "https://appleid.apple.com/auth/authorize"

        fun sha256(value: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray()),
        )
    }
}

// 애플 증표: identity token 그대로(iOS·Apple JS) 또는 웹 방식(Android) 콜백을 거친 결과.
// 로그인·연결의 요청 본문이고 핸들러는 @Valid로 형식만 본다
sealed interface AppleCredential : ProviderCredential {
    override val provider: IdentityProvider get() = IdentityProvider.APPLE
}

// idToken은 애플 identity token, nonce는 POST /v1/auth/apple/nonce가 준 값(인가 요청에 그대로 넣는다),
// code는 authorization code(애플 토큰으로 바꿔 두었다가 연결 해제·계정 삭제 때 폐기), displayName은 첫 인가 때만 오는 이름,
// redirectUri는 Apple JS(웹)가 인가 요청에 넣은 redirectURI 그대로(허용 목록 중 하나, code 교환에 쓴다. iOS는 보내지 않는다)
data class AppleIdTokenCredential(
    @field:NotBlank val idToken: String,
    @field:NotBlank val nonce: String,
    @field:Size(max = 1000) val code: String? = null,
    @field:Size(max = 200) val displayName: String? = null,
    @field:Size(max = 500) val redirectUri: String? = null,
) : AppleCredential

// 웹 방식의 마지막 단계: 콜백이 앱 주소로 돌려준 1회용 code와 앱이 만든 verifier(apple-web/start에 보낸 해시의 원래 값)
data class AppleWebCredential(val code: UUID, @field:NotBlank val verifier: String) : AppleCredential

// 애플 계정: email은 받은 그대로(가린 이메일일 수 있다), 이름은 첫 인가 때만 온다. clientId는 토큰을 받은 앱(번들 ID 또는 Services ID),
// refreshToken은 authorization code를 바꿔 받은 애플 토큰(로그인·연결 뒤 보관했다가 연결 해제·계정 삭제 때 폐기, 키가 없거나 교환이 실패하면 없다)
data class AppleIdentity(
    override val subject: String,
    override val email: String?,
    override val displayName: String?,
    val clientId: String,
    val refreshToken: String?,
) : ExternalIdentity {
    override val provider: IdentityProvider get() = IdentityProvider.APPLE
    override val avatarUrl: String? get() = null
    override val username: String? get() = null

    // 이름은 첫 인가 때만 오므로 비어 오면 보내지 않은 것으로 보고 다시 로그인해도 저장된 이름을 그대로 둔다
    override val unsentFields: Set<IdentityField>
        get() = if (displayName == null) setOf(IdentityField.DISPLAY_NAME) else emptySet()
}
