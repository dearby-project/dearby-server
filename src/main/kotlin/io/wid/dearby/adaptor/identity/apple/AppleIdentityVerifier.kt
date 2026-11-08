package io.wid.dearby.adaptor.identity.apple

import io.wid.dearby.adaptor.identity.claimValidator
import io.wid.dearby.adaptor.identity.decodeIdToken
import io.wid.dearby.adaptor.identity.idTokenDecoder
import io.wid.dearby.adaptor.identity.requireNonce
import io.wid.dearby.adaptor.identity.requireSubject
import io.wid.dearby.application.auth.AppleCredential
import io.wid.dearby.application.auth.AppleIdTokenCredential
import io.wid.dearby.application.auth.AppleIdentity
import io.wid.dearby.application.auth.AppleWebCallback
import io.wid.dearby.application.auth.AppleWebCredential
import io.wid.dearby.application.auth.ProviderCredential
import io.wid.dearby.application.auth.SignInState
import io.wid.dearby.application.auth.SignInStep
import io.wid.dearby.application.auth.cleanDisplayName
import io.wid.dearby.application.auth.newNonce
import io.wid.dearby.application.auth.required.AppleWebFlow
import io.wid.dearby.application.auth.required.IdentityVerifier
import io.wid.dearby.application.auth.required.NonceIssuer
import io.wid.dearby.application.auth.required.SignInStateRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.user.IdentityProvider
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.security.oauth2.jwt.JwtClaimNames
import org.springframework.stereotype.Component
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

// 애플 로그인 확인(docs/api/auth.md "애플"). iOS·웹(Apple JS)은 identity token을 보내고(AppleIdTokenCredential),
// Android는 웹 방식(Services ID, 서버 콜백)을 거친 1회용 결과를 보낸다(AppleWebCredential).
// identity token: 애플 공개키 서명, iss https://appleid.apple.com, aud(APPLE_CLIENT_IDS 중 하나), 만료, nonce(서버가 발급, 1회용 10분).
// authorization code는 .p8 키로 애플 refresh token으로 바꿔 AppleIdentity에 담는다(연결 해제·계정 삭제 때 폐기, App Store 심사 기준 5.1.1(v))
@Component
@EnableConfigurationProperties(AppleProperties::class)
class AppleIdentityVerifier(
    private val properties: AppleProperties,
    private val states: SignInStateRepository,
    private val appleTokens: RestAppleTokenClient,
    requestFactory: ClientHttpRequestFactory,
) : IdentityVerifier,
    NonceIssuer,
    AppleWebFlow {

    override val provider = IdentityProvider.APPLE

    private val log = LoggerFactory.getLogger(javaClass)
    private val decoder = idTokenDecoder(
        properties.jwkSetUri,
        requestFactory,
        claimValidator(JwtClaimNames.ISS) { it.getClaimAsString(JwtClaimNames.ISS) == ISSUER },
        claimValidator(JwtClaimNames.AUD) { jwt -> jwt.audience.orEmpty().any { it in properties.allowedClientIds } },
    )

    // 앱(iOS)·웹이 애플 인가 요청에 그대로 넣을 nonce. 상태 id는 nonce에서 정해지는 UUID(nonce는 256비트 난수라 추측할 수 없다)
    override fun issueNonce(): String {
        requireConfigured()
        val nonce = newNonce()
        states.issue(SignInStep.NONCE, SignInState(provider, nonce = nonce), stateId(nonce))
        return nonce
    }

    // 웹 방식(Android): 앱이 만든 verifier의 SHA-256(base64url)을 받아 두고 애플 인가 주소를 준다. 콜백 결과는 그 verifier를 가진 앱만 바꿔 갈 수 있다.
    // Services ID·콜백 주소가 없으면 503 PROVIDER_DISABLED
    override fun start(verifierHash: String): String {
        requireConfigured()
        val servicesId = properties.servicesId?.takeIf { it.isNotBlank() }
            ?: throw IdentityVerifier.disabled(NAME, "dearby.apple.services-id(APPLE_SERVICES_ID) missing")
        val callbackUrl = properties.callbackUrl?.takeIf { it.isNotBlank() }
            ?: throw IdentityVerifier.disabled(NAME, "dearby.apple.callback-url(APPLE_CALLBACK_URL) missing")
        val nonce = newNonce()
        val state = states.issue(SignInStep.NONCE, SignInState(provider, nonce = nonce, verifierHash = verifierHash))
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
    override fun complete(callback: AppleWebCallback): URI {
        val state = callback.state
        val idToken = callback.idToken
        if (callback.error != null || state == null || idToken == null) {
            return appRedirect("error", if (callback.error == "user_cancelled_authorize") "cancelled" else "failed")
        }
        return try {
            requireConfigured()
            val started = states.consume(UUID.fromString(state), SignInStep.NONCE, provider)
                ?.takeIf { it.verifierHash != null }
                ?: throw AuthenticationFailedException("로그인 요청이 없거나 만료되었습니다")
            val identity = withAppleToken(
                decode(idToken, started.nonce!!).copy(displayName = cleanDisplayName(callback.displayName)),
                callback.authorizationCode,
            )
            val code = states.issue(
                SignInStep.CALLBACK,
                SignInState(provider, verifierHash = started.verifierHash, identity = identity),
            )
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

    override fun verify(credential: ProviderCredential): AppleIdentity {
        check(credential is AppleCredential) { "Not an Apple credential: ${credential.provider}" }
        requireConfigured()
        return when (credential) {
            is AppleIdTokenCredential -> verifyIdToken(credential)
            is AppleWebCredential -> verifyWebResult(credential)
        }
    }

    // nonce는 한 번만 쓴다. 클라이언트는 받은 nonce를 해시하지 않고 그대로 인가 요청에 넣는다
    private fun verifyIdToken(credential: AppleIdTokenCredential): AppleIdentity {
        val issued = states.consume(stateId(credential.nonce), SignInStep.NONCE, provider)
            ?.takeIf { it.verifierHash == null }?.nonce
            ?.takeIf { MessageDigest.isEqual(it.toByteArray(), credential.nonce.toByteArray()) }
            ?: throw AuthenticationFailedException("nonce가 없거나 만료되었습니다")
        return withAppleToken(
            decode(credential.idToken, issued).copy(displayName = cleanDisplayName(credential.displayName)),
            credential.code,
        )
    }

    // 웹 방식의 마지막 단계: 콜백이 저장한 결과를 verifier로 꺼낸다. 실패하면 처음부터 다시
    private fun verifyWebResult(credential: AppleWebCredential): AppleIdentity {
        val callback = states.consume(credential.code, SignInStep.CALLBACK, provider)
            ?: throw AuthenticationFailedException("로그인 결과가 없거나 만료되었습니다")
        if (!MessageDigest.isEqual(sha256(credential.verifier).toByteArray(), callback.verifierHash!!.toByteArray())) {
            throw AuthenticationFailedException("로그인 결과를 확인하지 못했습니다")
        }
        return callback.identity!!
    }

    // identity token을 확인해 애플 계정(sub, email, 토큰을 받은 앱)을 만든다. 애플 토큰을 받고 폐기할 때 같은 client_id를 쓴다
    private fun decode(idToken: String, nonce: String): AppleIdentity {
        val jwt = decoder.decodeIdToken(idToken, NAME)
        jwt.requireNonce(nonce, NAME)
        val clientId = jwt.audience.orEmpty().firstOrNull { it in properties.allowedClientIds }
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
    private fun withAppleToken(identity: AppleIdentity, authorizationCode: String?): AppleIdentity {
        val code = authorizationCode?.takeIf { it.isNotBlank() } ?: return identity
        return identity.copy(refreshToken = appleTokens.refreshToken(code, identity.clientId))
    }

    private fun appRedirect(name: String, value: String): URI =
        UriComponentsBuilder.fromUriString(properties.appRedirectUri).queryParam(name, value).build().toUri()

    private fun callbackFailed(e: RuntimeException): URI {
        log.info("Apple callback rejected: {}", e.message)
        return appRedirect("error", "failed")
    }

    private fun requireConfigured() {
        if (properties.allowedClientIds.isEmpty()) {
            throw IdentityVerifier.disabled(NAME, "dearby.apple.client-ids(APPLE_CLIENT_IDS) missing")
        }
    }

    private companion object {
        const val NAME = "애플"
        const val ISSUER = "https://appleid.apple.com"
        const val AUTHORIZE_URL = "https://appleid.apple.com/auth/authorize"

        fun stateId(nonce: String): UUID = UUID.nameUUIDFromBytes("dearby/apple/nonce/$nonce".toByteArray())

        fun sha256(value: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray()),
        )
    }
}
