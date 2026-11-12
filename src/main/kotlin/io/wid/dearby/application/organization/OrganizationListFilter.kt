package io.wid.dearby.application.organization

import io.wid.dearby.domain.organization.OrganizationKind
import io.wid.dearby.domain.organization.Region
import io.wid.dearby.domain.organization.SchoolCategory

// 조직 목록 조건(docs/api/organization.md "GET /v1/organizations"). verified는 확인 여부(미확인은 운영자만 본다), query는 이름 검색,
// kinds는 종류(비면 모두), schoolCategories는 학교 갈래(#210, 비면 모두이고 주면 학교만), topLevel은 상위 조직이 없는 조직만,
// region은 그 지역(#228, 시군구가 없으면 시도 전체)의 조직만이다. queryRegions는 서비스가 query에서 푼 지역 낱말이다(없으면 null).
// 조건은 모두 함께 맞아야 한다
data class OrganizationListFilter(
    val verified: Boolean,
    val query: String?,
    val kinds: Set<OrganizationKind>,
    val schoolCategories: Set<SchoolCategory>,
    val topLevel: Boolean,
    val region: Region?,
    val queryRegions: QueryRegions? = null,
)

// 검색어의 지역 풀이(#228). terms는 지역 낱말마다 그 낱말이 가리키는 지역들이다("중구"는 여러 시도의 중구, "광주"는 전남광주와
// 경기 광주시): 낱말끼리는 모두, 한 낱말 안에서는 하나만 맞으면 된다. rest는 지역 낱말을 뺀 나머지 낱말(공백으로 이음, 없으면 null)
data class QueryRegions(val terms: List<Set<Region>>, val rest: String?)
