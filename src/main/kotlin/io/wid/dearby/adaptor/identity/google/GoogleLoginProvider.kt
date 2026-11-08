package io.wid.dearby.adaptor.identity.google

import io.wid.dearby.adaptor.identity.claimValidator
import io.wid.dearby.adaptor.identity.cleanDisplayName
import io.wid.dearby.adaptor.identity.decodeIdToken
import io.wid.dearby.adaptor.identity.idTokenDecoder
import io.wid.dearby.adaptor.identity.requireNonce
import io.wid.dearby.adaptor.identity.requireSubject
import io.wid.dearby.application.auth.SignInState
import io.wid.dearby.application.auth.SignInStep
import io.wid.dearby.application.auth.newNonce
import io.wid.dearby.application.auth.required.ExternalIdentity
import io.wid.dearby.application.auth.required.LoginProvider
import io.wid.dearby.application.auth.required.ProviderCredential
import io.wid.dearby.application.auth.required.SignInStateRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.user.IdentityProvider
import jakarta.validation.constraints.NotBlank
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.core.convert.converter.Converter
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.security.oauth2.jwt.JwtClaimNames
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.util.UUID

// 구글 로그인 확인(docs/api/auth.md "구글"): 서버가 발급한 nonce(1회용 10분)를 소비하고, 앱의 구글 SDK가 받은 ID 토큰을
// 구글 공개키 서명·iss(두 표기)·aud(허용 client id 중 하나)·만료·nonce로 확인한다. 구글 토큰은 받지 않으므로 폐기할 것도 없다
@Component
@EnableConfigurationProperties(GoogleProperties::class)
class GoogleLoginProvider(
    private val googleProperties: GoogleProperties,
    private val signInStateRepository: SignInStateRepository,
    clientHttpRequestFactory: ClientHttpRequestFactory,
) : LoginProvider {

    override val provider = IdentityProvider.GOOGLE

    private val decoder = idTokenDecoder(
        googleProperties.jwkSetUri,
        clientHttpRequestFactory,
        claimValidator(JwtClaimNames.ISS) { it.getClaimAsString(JwtClaimNames.ISS) in ISSUERS },
        claimValidator(JwtClaimNames.AUD) { jwt ->
            jwt.audience.orEmpty().any { it in googleProperties.allowedClientIds }
        },
    ).apply {
        // 기본 변환은 iss를 URL로 바꾸는데 구글의 두 번째 표기(accounts.google.com)는 URL이 아니다. 문자열 그대로 두고 위에서 비교한다
        setClaimSetConverter(
            MappedJwtClaimSetConverter.withDefaults(mapOf(JwtClaimNames.ISS to Converter<Any, Any> { it })),
        )
    }

    // 앱이 구글 SDK 요청에 그대로 넣을 nonce. 응답은 nonce만이라 상태 id는 nonce에서 정해지는 UUID로 둔다(nonce는 256비트 난수라 추측할 수 없다)
    override fun issueNonce(): String {
        requireConfigured()
        val nonce = newNonce()
        signInStateRepository.issue(SignInStep.NONCE, SignInState(provider, nonce = nonce), stateId(nonce))
        return nonce
    }

    override fun verify(credential: ProviderCredential): GoogleIdentity {
        check(credential is GoogleCredential) { "Not a Google credential: ${credential.provider}" }
        requireConfigured()
        // nonce는 한 번만 쓴다. ID 토큰의 nonce 클레임은 앱이 SDK 요청에 넣은 값이 그대로 돌아온다(해시하지 않는다)
        val issued = signInStateRepository.consume(stateId(credential.nonce), SignInStep.NONCE, provider)?.nonce
            ?.takeIf { MessageDigest.isEqual(it.toByteArray(), credential.nonce.toByteArray()) }
            ?: throw AuthenticationFailedException("nonce가 없거나 만료되었습니다")
        val jwt = decoder.decodeIdToken(credential.idToken, NAME)
        jwt.requireNonce(issued, NAME)
        // 인증되지 않은 이메일은 저장하지 않는다. 이름·사진은 프로필을 채울 때 쓸 수 있게 남긴다(사진 주소가 저장 칸보다 길면 버린다)
        val email = jwt.getClaimAsString("email")
            ?.takeIf { it.isNotBlank() && jwt.getClaimAsBoolean("email_verified") == true }
        val picture = jwt.getClaimAsString("picture")?.takeIf { it.isNotBlank() && it.length <= MAX_AVATAR_URL }
        return GoogleIdentity(jwt.requireSubject(NAME), email, cleanDisplayName(jwt.getClaimAsString("name")), picture)
    }

    private fun requireConfigured() {
        if (googleProperties.allowedClientIds.isEmpty()) {
            throw LoginProvider.disabled(NAME, "dearby.google.client-ids(GOOGLE_CLIENT_IDS) missing")
        }
    }

    private companion object {
        const val NAME = "구글"
        const val MAX_AVATAR_URL = 500 // user_identities.avatar_url

        // 구글은 두 표기를 모두 iss로 쓴다
        val ISSUERS = setOf("https://accounts.google.com", "accounts.google.com")

        fun stateId(nonce: String): UUID = UUID.nameUUIDFromBytes("dearby/google/nonce/$nonce".toByteArray())
    }
}

// 앱의 구글 SDK가 받은 ID 토큰과 POST /v1/auth/google/nonce가 준 nonce(그 토큰의 nonce 클레임과 같아야 한다).
// 로그인·연결의 요청 본문이고 핸들러는 @Valid로 형식만 본다
data class GoogleCredential(@field:NotBlank val idToken: String, @field:NotBlank val nonce: String) :
    ProviderCredential {
    override val provider: IdentityProvider get() = IdentityProvider.GOOGLE
}

// 구글 계정: sub, 인증된 email, name, picture
data class GoogleIdentity(
    override val subject: String,
    override val email: String?,
    override val displayName: String?,
    override val avatarUrl: String?,
) : ExternalIdentity {
    override val provider: IdentityProvider get() = IdentityProvider.GOOGLE
}
