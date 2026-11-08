package io.wid.dearby.application.project

import io.wid.dearby.application.project.required.AppLinkResolver
import io.wid.dearby.domain.project.AppLinkType
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class AppLinkResolverConfig {

    // 링크 종류별 처리 구현을 AppLinkType 키로 모은다(IdentityVerifierConfig와 같은 방식: Spring 기본 Map 주입은 빈 이름이 키라 목록을 받아 직접 만든다).
    // 같은 종류의 구현이 둘이거나 구현이 없는 종류가 있으면 기동하지 않는다
    @Bean
    fun appLinkResolvers(appLinkResolvers: List<AppLinkResolver>): Map<AppLinkType, AppLinkResolver> {
        val byType = appLinkResolvers.groupBy { it.appLinkType }
        val duplicated = byType.filterValues { it.size > 1 }.keys
        check(duplicated.isEmpty()) { "같은 링크 종류의 처리 구현이 둘 이상입니다: $duplicated" }
        val missing = AppLinkType.entries - byType.keys
        check(missing.isEmpty()) { "처리 구현이 없는 링크 종류가 있습니다: $missing" }
        return byType.mapValues { it.value.single() }
    }
}
