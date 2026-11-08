package io.wid.dearby.domain.organization

// 조직: 프로그램을 여는 주체(2026-11-09 사용자 결정). user·profile·project와 서로 참조하지 않는다.
// parentId는 상위 조직(없으면 최상위). 로고가 없으면 썸네일을 brandColor(#RRGGBB 대문자, 없으면 앱 기본색) 바탕에 initial로 그린다
data class Organization(
    val id: OrganizationId,
    val slug: String,
    val name: String,
    val description: String?,
    val parentId: OrganizationId?,
    val logoUrl: String?,
    val brandColor: String?,
    val initial: String,
)
