package io.wid.dearby.application.organization

import io.wid.dearby.domain.organization.OrganizationId

// 이름 순 조직 목록의 한 쪽과 전체 수: 목록은 모든 조직, 하위 조직 목록은 그 조직의 바로 아래 조직을 센다.
// childCounts는 쪽의 조직마다 확인된 바로 아래 하위 조직 수(없으면 빠진다), businessGroups는 쪽 가운데 기업집단이다(#210)
data class OrganizationPage(
    val organizations: List<OrganizationView>,
    val totalCount: Int,
    val childCounts: Map<OrganizationId, Int>,
    val businessGroups: Set<OrganizationId>,
)
