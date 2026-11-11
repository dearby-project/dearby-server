package io.wid.dearby.adaptor.identity.firebase

import io.wid.dearby.adaptor.identity.claimValidator
import io.wid.dearby.adaptor.identity.idTokenDecoder
import io.wid.dearby.application.contactverification.required.ContactTokenVerifier
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.contactverification.ContactVerificationErrors
import io.wid.dearby.domain.profile.ContactType
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.core.env.Environment
import org.springframework.core.env.Profiles
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.JwtClaimNames
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.security.oauth2.jwt.JwtIssuerValidator
import org.springframework.stereotype.Component
import java.net.URI
import java.time.Duration
import java.time.Instant

// Firebase ID 토큰 확인(이메일 #163, 전화 #164, docs/api/phone-verification.md "토큰 확인"). Firebase 문서의 "서드파티 JWT 라이브러리로 ID 토큰 확인" 항목을 본다:
// RS256 서명(securetoken 공개 키, kid로 고른다), exp(60초 여유), iat·auth_time이 미래가 아님, aud = 프로젝트 id,
// iss = https://securetoken.google.com/{프로젝트 id}, sub가 비지 않음. 그리고 우리 규칙: auth_time 5분 이내, 종류마다의 로그인 방법(firebase.sign_in_provider)과 값 클레임.
// 공통 클레임은 디코더 하나가 보고(공개 키 캐시도 하나) 종류마다의 클레임은 디코드한 뒤 본다.
// 공개 키는 처음 쓸 때 받아 Spring·Nimbus 기본 캐시(5분, 모르는 kid면 다시 받기)로 둔다. 응답의 max-age(보통 몇 시간)보다 자주 받아 낡은 키를 쓰지 않는다.
// 토큰 오류는 로그인처럼 401이 아니라 400 …_TOKEN_INVALID다(로그인한 사용자가 받으므로 세션이 끝난 것으로 읽지 않게)
@Component
@EnableConfigurationProperties(FirebaseProperties::class)
class FirebaseTokenVerifier(
    firebaseProperties: FirebaseProperties,
    clientHttpRequestFactory: ClientHttpRequestFactory,
    environment: Environment,
) : ContactTokenVerifier {

    private val log = LoggerFactory.getLogger(javaClass)
    private val projectId = firebaseProperties.projectId?.trim()?.ifEmpty { null }
    private val decoder: JwtDecoder? = projectId?.let {
        decoder(it, jwkSetUri(firebaseProperties.localJwkSetUri, environment), clientHttpRequestFactory)
    }

    override val enabled: Boolean get() = decoder != null

    override fun verify(type: ContactType, idToken: String): String {
        val decoder = decoder ?: throw ContactVerificationErrors.disabled(type)
        val jwt = try {
            decoder.decode(idToken)
        } catch (e: BadJwtException) {
            throw ContactVerificationErrors.tokenInvalid(type, e.message.orEmpty(), e)
        } catch (e: JwtException) {
            throw UpstreamFailedException(
                "${ContactVerificationErrors.noun(type)} 인증을 지금 확인할 수 없습니다. 잠시 뒤 다시 시도해 주세요",
                "Firebase ID token not verified: ${e.message}",
                cause = e,
            )
        }
        // 로그인 방법은 비밀이 아니라 틀린 값을 로그에 함께 남긴다(Firebase가 다른 값을 주면 운영 로그로 알 수 있게)
        val provider = jwt.getClaimAsMap(FIREBASE)?.get(SIGN_IN_PROVIDER) as? String
        val (expectedProvider, valueClaim) = when (type) {
            ContactType.PHONE -> PHONE_PROVIDER to PHONE_NUMBER
            ContactType.EMAIL -> EMAIL_PROVIDER to EMAIL
            else -> error("Not a verifiable contact: $type")
        }
        if (provider != expectedProvider) {
            throw ContactVerificationErrors.tokenInvalid(type, "$FIREBASE.$SIGN_IN_PROVIDER=$provider")
        }
        // 이메일은 Firebase가 주소를 확인했다는 표시가 있어야 한다(이메일 링크 로그인이면 참이다)
        if (type == ContactType.EMAIL && jwt.getClaimAsBoolean(EMAIL_VERIFIED) != true) {
            throw ContactVerificationErrors.tokenInvalid(type, EMAIL_VERIFIED)
        }
        return jwt.getClaimAsString(valueClaim)?.takeIf { it.isNotBlank() }
            ?: throw ContactVerificationErrors.tokenInvalid(type, valueClaim)
    }

    // 로컬 확인용 주소는 local 프로필이고 이 컴퓨터(localhost·127.0.0.1·::1)의 주소일 때만 쓴다. 다른 때 값이 있으면 기동을 멈춘다(설정 실수를 숨기지 않는다)
    private fun jwkSetUri(localJwkSetUri: String?, environment: Environment): String {
        val local = localJwkSetUri?.trim()?.ifEmpty { null } ?: return JWK_SET_URI
        check(environment.acceptsProfiles(Profiles.of("local"))) {
            "dearby.firebase.local-jwk-set-uri is only for the local profile"
        }
        check(URI.create(local).host in LOOPBACK_HOSTS) {
            "dearby.firebase.local-jwk-set-uri must be a loopback address"
        }
        log.warn(
            "Firebase ID tokens are verified with local test keys from {} (dearby.firebase.local-jwk-set-uri)",
            local,
        )
        return local
    }

    private companion object {
        // Firebase 문서의 공개 키(x509 꼴 robot/v1/metadata/x509/securetoken@system.gserviceaccount.com)와 같은 키의 JWK 꼴
        const val JWK_SET_URI =
            "https://www.googleapis.com/service_accounts/v1/jwk/" + "securetoken@system.gserviceaccount.com"
        const val ISSUER_PREFIX = "https://securetoken.google.com/"
        const val AUTH_TIME = "auth_time"
        const val FIREBASE = "firebase"
        const val SIGN_IN_PROVIDER = "sign_in_provider"
        const val PHONE_PROVIDER = "phone"
        const val PHONE_NUMBER = "phone_number"

        // 이메일 링크 로그인(signInWithEmailLink)의 토큰은 이메일 제공자(EmailAuthProvider, 제공자 id password)로 로그인한 것이다.
        // emailLink는 로그인 방법(sign-in method)의 이름이고 토큰의 제공자 값이 아니다. 구글·애플 같은 다른 제공자의 토큰도 email_verified가
        // 참일 수 있지만 그 제공자가 확인한 주소라 받지 않는다(docs/api/email-verification.md "토큰 확인")
        const val EMAIL_PROVIDER = "password"
        const val EMAIL = "email"
        const val EMAIL_VERIFIED = "email_verified"
        val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "[::1]")
        val CLOCK_SKEW: Duration = Duration.ofSeconds(60) // exp 검사(JwtValidators 기본)와 같은 여유
        val MAX_AUTH_AGE: Duration = Duration.ofMinutes(5) // 인증(문자 코드·이메일 링크)을 마친 뒤 이 안에 보내야 한다

        fun decoder(projectId: String, jwkSetUri: String, requestFactory: ClientHttpRequestFactory) = idTokenDecoder(
            jwkSetUri,
            requestFactory,
            JwtIssuerValidator(ISSUER_PREFIX + projectId),
            claimValidator(JwtClaimNames.AUD) { projectId in it.audience.orEmpty() },
            claimValidator(JwtClaimNames.IAT) { notFuture(it.issuedAt) },
            claimValidator(AUTH_TIME) { jwt ->
                val authTime = jwt.getClaimAsInstant(AUTH_TIME)
                notFuture(authTime) && authTime!! >= Instant.now() - MAX_AUTH_AGE
            },
            claimValidator(JwtClaimNames.SUB) { !it.subject.isNullOrBlank() },
        )

        fun notFuture(at: Instant?) = at != null && at <= Instant.now() + CLOCK_SKEW
    }
}
