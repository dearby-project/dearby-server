package io.wid.dearby.application.project

import io.wid.dearby.application.project.required.AppLinkResolver
import io.wid.dearby.domain.project.AppLinkType
import org.springframework.stereotype.Component

// 링크 종류별 처리 구현을 AppLinkType 키로 모아 고른다(종류를 고르는 곳은 여기 하나다, LoginProviders와 같은 방식).
// Spring 기본 Map 주입(빈 이름이 키)을 쓰지 않으려고 구현 빈 목록을 받아 직접 묶는다. 같은 종류의 구현이 둘이거나 구현이 없는 종류가 있으면 기동하지 않는다
@Component
class AppLinkResolvers(appLinkResolvers: List<AppLinkResolver>) {

    private val byType: Map<AppLinkType, AppLinkResolver>

    init {
        val grouped = appLinkResolvers.groupBy { it.appLinkType }
        val duplicated = grouped.filterValues { it.size > 1 }.keys
        check(duplicated.isEmpty()) { "같은 링크 종류의 처리 구현이 둘 이상입니다: $duplicated" }
        val missing = AppLinkType.entries - grouped.keys
        check(missing.isEmpty()) { "처리 구현이 없는 링크 종류가 있습니다: $missing" }
        byType = grouped.mapValues { it.value.single() }
    }

    operator fun get(appLinkType: AppLinkType): AppLinkResolver = byType.getValue(appLinkType)
}
