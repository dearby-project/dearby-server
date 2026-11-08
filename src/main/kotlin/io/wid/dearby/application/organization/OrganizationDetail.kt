package io.wid.dearby.application.organization

import io.wid.dearby.domain.organization.Organization

// 조직 하나와 상위 조직 사슬(최상위부터 바로 위 상위 조직까지), 바로 아래 하위 조직(이름 순)
data class OrganizationDetail(
    val organization: Organization,
    val ancestors: List<Organization>,
    val children: List<Organization>,
)
