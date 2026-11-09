package io.wid.dearby.application.organization

// 이름 순 조직 목록의 한 쪽과 전체 수: 목록은 모든 조직, 하위 조직 목록은 그 조직의 바로 아래 조직을 센다
data class OrganizationPage(val organizations: List<OrganizationView>, val totalCount: Int)
