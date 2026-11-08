package io.wid.dearby.application.auth.required

import io.wid.dearby.application.auth.ExternalIdentity
import io.wid.dearby.application.auth.ProviderCredential
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.user.IdentityProvider

// 간편 로그인 제공자 하나의 증표 확인. 구현은 제공자마다 하나씩 adaptor/identity에 있고 AuthService가 provider로 골라 쓴다(IdentityVerifierConfig)
interface IdentityVerifier {

    val provider: IdentityProvider

    /**
     * 증표를 확인하고 외부 계정을 돌려준다. 제공자 네트워크 호출이 있어 트랜잭션 밖에서 부른다. 꺼져 있으면 증표를 보기 전에 끝낸다.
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
    fun verify(credential: ProviderCredential): ExternalIdentity

    companion object {
        const val PROVIDER_DISABLED = "PROVIDER_DISABLED"

        // 설정이 비어 꺼진 제공자. providerName은 응답 문장에 들어가는 이름(디스코드·구글·애플), logMessage는 빠진 설정
        fun disabled(providerName: String, logMessage: String) =
            ServiceUnavailableException("$providerName 로그인을 지금 쓸 수 없습니다", logMessage, PROVIDER_DISABLED)
    }
}
