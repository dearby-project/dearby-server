package io.wid.dearby.application.organization

import io.wid.dearby.domain.organization.Organization

// 이름 순 조직 목록의 한 쪽과 전체 조직 수
data class OrganizationPage(val organizations: List<Organization>, val totalCount: Int)
