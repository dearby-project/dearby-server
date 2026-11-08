package io.wid.dearby.application.auth

import io.wid.dearby.application.auth.required.IdentityVerifier
import io.wid.dearby.domain.user.IdentityProvider
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class IdentityVerifierConfig {

    // 제공자별 확인 구현을 IdentityProvider 키로 모은다. Spring 기본 Map 주입(빈 이름이 키)을 쓰지 않으려고 목록을 받아 직접 만든다.
    // 같은 제공자의 구현이 둘이거나 구현이 없는 제공자가 있으면 기동하지 않는다
    @Bean
    fun identityVerifiers(verifiers: List<IdentityVerifier>): Map<IdentityProvider, IdentityVerifier> {
        val byProvider = verifiers.groupBy { it.provider }
        val duplicated = byProvider.filterValues { it.size > 1 }.keys
        check(duplicated.isEmpty()) { "같은 로그인 제공자의 확인 구현이 둘 이상입니다: $duplicated" }
        val missing = IdentityProvider.entries - byProvider.keys
        check(missing.isEmpty()) { "확인 구현이 없는 로그인 제공자가 있습니다: $missing" }
        return byProvider.mapValues { it.value.single() }
    }
}
