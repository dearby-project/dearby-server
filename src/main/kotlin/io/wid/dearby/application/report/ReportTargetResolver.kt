package io.wid.dearby.application.report

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.report.ReportDomain

// 신고 도메인 하나의 대상 찾기. 구현은 도메인마다 하나씩 이 패키지에 있고 ReportTargetResolvers가 도메인으로 골라 준다
// (2026-11-09 사용자 결정: 대상 식별자는 본문으로 받고, 도메인마다 찾는 방법이 달라 전략으로 나눈다).
// 구현이 그 도메인의 서비스를 부른다(report → profile 한 방향). 그 도메인은 report를 모른다
interface ReportTargetResolver {

    val reportDomain: ReportDomain

    /**
     * 신고 본문의 대상 식별자로 대상을 찾는다.
     * @throws InvalidInputException 이 도메인의 대상 식별자가 본문에 없을 때
     * @throws NotFoundException 대상이 없을 때
     */
    @Throws(InvalidInputException::class, NotFoundException::class)
    fun resolve(reportDraft: ReportDraft): ReportTarget
}
