package io.wid.dearby.application.organization

import io.wid.dearby.domain.organization.OrganizationDesignation
import io.wid.dearby.domain.organization.OrganizationIdentifier

// 조직 하나와 상위 조직 사슬(최상위부터 바로 위 상위 조직까지). 하위 조직은 따로 쪽을 나눠 읽는다(OrganizationService.children).
// 식별 번호 · 연도별 표시(#176)는 조직 상세(조회 · 만들기 · 고치기 · 확인)만 채운다. 프로그램 · 프로필이 쓰는 findDetails는 빈 목록이다
data class OrganizationDetail(
    val organization: OrganizationView,
    val ancestors: List<OrganizationView>,
    val identifiers: List<OrganizationIdentifier> = emptyList(),
    val designations: List<OrganizationDesignation> = emptyList(),
)
