package io.wid.dearby.application.organization

// 조직 하나와 상위 조직 사슬(최상위부터 바로 위 상위 조직까지). 하위 조직은 따로 쪽을 나눠 읽는다(OrganizationService.children)
data class OrganizationDetail(val organization: OrganizationView, val ancestors: List<OrganizationView>)
