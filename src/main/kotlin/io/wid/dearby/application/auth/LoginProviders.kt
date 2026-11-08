package io.wid.dearby.application.auth

import io.wid.dearby.application.auth.required.ExternalIdentity
import io.wid.dearby.application.auth.required.LoginProvider
import io.wid.dearby.application.auth.required.ProviderCredential
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.user.IdentityProvider
import org.springframework.stereotype.Component

// 제공자별 구현을 IdentityProvider 키로 모아 고른다(제공자를 고르는 곳은 여기 하나다). Spring 기본 Map 주입(빈 이름이 키)을 쓰지 않으려고
// 구현 빈 목록을 받아 직접 묶는다. 같은 제공자의 구현이 둘이거나 구현이 없는 제공자가 있으면 기동하지 않는다
@Component
class LoginProviders(loginProviders: List<LoginProvider>) {

    private val byProvider: Map<IdentityProvider, LoginProvider>

    init {
        val grouped = loginProviders.groupBy { it.provider }
        val duplicated = grouped.filterValues { it.size > 1 }.keys
        check(duplicated.isEmpty()) { "같은 로그인 제공자의 구현이 둘 이상입니다: $duplicated" }
        val missing = IdentityProvider.entries - grouped.keys
        check(missing.isEmpty()) { "구현이 없는 로그인 제공자가 있습니다: $missing" }
        byProvider = grouped.mapValues { it.value.single() }
    }

    operator fun get(provider: IdentityProvider): LoginProvider = byProvider.getValue(provider)

    /**
     * 증표를 그 제공자의 구현으로 확인한다(LoginProvider.verify).
     * @throws AuthenticationFailedException 증표가 틀렸거나 nonce·인가 코드가 없거나 만료·이미 쓰였을 때
     * @throws InvalidInputException 증표가 그 제공자의 요청 규칙에 맞지 않을 때
     * @throws ServiceUnavailableException 제공자 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws UpstreamFailedException 제공자가 응답하지 않거나 예상하지 못한 오류를 냈을 때
     */
    @Throws(
        AuthenticationFailedException::class,
        InvalidInputException::class,
        ServiceUnavailableException::class,
        UpstreamFailedException::class,
    )
    fun verify(credential: ProviderCredential): ExternalIdentity = get(credential.provider).verify(credential)
}
