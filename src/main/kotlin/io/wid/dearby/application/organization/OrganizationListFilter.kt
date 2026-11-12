package io.wid.dearby.application.organization

import io.wid.dearby.domain.organization.OrganizationKind
import io.wid.dearby.domain.organization.SchoolCategory

// 조직 목록 조건(docs/api/organization.md "GET /v1/organizations"). verified는 확인 여부(미확인은 운영자만 본다), query는 이름 검색,
// kinds는 종류(비면 모두), schoolCategories는 학교 갈래(#210, 비면 모두이고 주면 학교만), topLevel은 상위 조직이 없는 조직만이다.
// 조건은 모두 함께 맞아야 한다
data class OrganizationListFilter(
    val verified: Boolean = true,
    val query: String? = null,
    val kinds: Set<OrganizationKind> = emptySet(),
    val schoolCategories: Set<SchoolCategory> = emptySet(),
    val topLevel: Boolean = false,
)
