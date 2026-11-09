package io.wid.dearby.application.auth.required

import io.wid.dearby.application.user.required.IdentityProfile
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.IdentityProvider

// 간편 로그인 제공자 하나. 구현은 제공자마다 하나씩 adaptor/identity에 있고 LoginProviders가 provider로 골라 준다.
// 증표 확인은 모든 제공자가 구현하고, 나머지는 기본 동작을 바꿀 제공자만 구현한다
interface LoginProvider {

    val provider: IdentityProvider

    /**
     * 증표를 확인하고 외부 계정을 돌려준다. 제공자 네트워크 호출이 있어 트랜잭션 밖에서 부른다. 꺼져 있으면 증표를 보기 전에 끝낸다.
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
    fun verify(credential: ProviderCredential): ExternalIdentity

    /**
     * 증표에 넣을 1회용 nonce(10분). 발급한 nonce는 verify가 소비한다. 기본은 nonce를 쓰지 않는 제공자다.
     * @throws InvalidInputException nonce를 쓰지 않는 제공자일 때
     * @throws ServiceUnavailableException 제공자 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     */
    @Throws(InvalidInputException::class, ServiceUnavailableException::class)
    fun issueNonce(): String = throw InvalidInputException("${provider.apiName} 로그인은 nonce를 쓰지 않습니다")

    // 로그인·연결이 끝난 뒤의 후처리(가입·연결 트랜잭션 밖). 실패해도 로그인·연결은 그대로 간다(AuthService가 로그만 남긴다). 기본: 할 일 없음
    fun afterSignIn(identity: ExternalIdentity) {}

    // 연결 해제·탈퇴·떼어 낼 때 폐기할 제공자 토큰. 살아 있는 연결로 찾으므로 끊거나 떼어 내기 전에 꺼낸다. 기본: 보관하는 토큰이 없다
    fun storedToken(identity: IdentityProfile): ProviderToken? = null

    // storedToken으로 꺼내 둔 토큰을 폐기하고 보관한 것을 지운다(트랜잭션 밖, 꺼낸 토큰이 없으면 null). 실패해도 해제·탈퇴는 막지 않는다.
    // 기본: 할 일 없음
    fun revoke(userId: UserId, token: ProviderToken?) {}

    companion object {
        // 설정이 비어 꺼진 제공자. providerName은 응답 문장에 들어가는 제공자 이름, logMessage는 빠진 설정
        fun disabled(providerName: String, logMessage: String) = ServiceUnavailableException(
            "$providerName 로그인을 지금 쓸 수 없습니다",
            logMessage,
            ServiceUnavailableException.PROVIDER_DISABLED,
        )
    }
}
