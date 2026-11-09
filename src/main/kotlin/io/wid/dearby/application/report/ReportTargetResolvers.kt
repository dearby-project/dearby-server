package io.wid.dearby.application.report

import io.wid.dearby.domain.report.ReportDomain
import org.springframework.stereotype.Component

// 신고 도메인별 대상 찾기 구현을 ReportDomain 키로 모아 고른다(도메인을 고르는 곳은 여기 하나다, LoginProviders·AppLinkResolvers와 같은 방식).
// Spring 기본 Map 주입(빈 이름이 키)을 쓰지 않으려고 구현 빈 목록을 받아 직접 묶는다. 같은 도메인의 구현이 둘이거나 구현이 없는 도메인이 있으면 기동하지 않는다
@Component
class ReportTargetResolvers(reportTargetResolvers: List<ReportTargetResolver>) {

    private val byDomain: Map<ReportDomain, ReportTargetResolver>

    init {
        val grouped = reportTargetResolvers.groupBy { it.reportDomain }
        val duplicated = grouped.filterValues { it.size > 1 }.keys
        check(duplicated.isEmpty()) { "같은 신고 도메인의 대상 찾기 구현이 둘 이상입니다: $duplicated" }
        val missing = ReportDomain.entries - grouped.keys
        check(missing.isEmpty()) { "대상 찾기 구현이 없는 신고 도메인이 있습니다: $missing" }
        byDomain = grouped.mapValues { it.value.single() }
    }

    operator fun get(reportDomain: ReportDomain): ReportTargetResolver = byDomain.getValue(reportDomain)
}
