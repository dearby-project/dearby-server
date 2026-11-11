package io.wid.dearby.application.organization

import io.wid.dearby.domain.organization.Organization

// 응답에 보여 줄 조직. logoUrl은 이 조직의 로고이고, 없으면 가장 가까운 상위 조직의 로고다(시안 ⑥·⑦의 로고 계승, #29).
// ancestorNames는 최상위부터 바로 위 상위 조직까지의 이름이다(#176: 목록 · 검색에서 "서울대학교 › 공과대학 › 컴퓨터공학부"처럼 그린다).
// autoIconUrl은 보여 줄 자동 아이콘이다(#176, 상위 조직의 것을 이어 쓸 수 있다)
data class OrganizationView(
    val organization: Organization,
    val logoUrl: String?,
    val ancestorNames: List<String> = emptyList(),
    val autoIconUrl: String? = null,
) {
    // 이 조직에 저장한 로고가 없어 상위 조직의 로고를 보여 준다
    val logoInherited: Boolean get() = organization.logoUrl == null && logoUrl != null

    // 이 조직의 자동 아이콘이 없어 상위 조직의 것을 보여 준다
    val autoIconInherited: Boolean get() = organization.autoLogo.iconUrl == null && autoIconUrl != null
}
