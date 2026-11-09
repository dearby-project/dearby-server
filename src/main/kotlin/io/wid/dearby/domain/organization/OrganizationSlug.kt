package io.wid.dearby.domain.organization

// 조직 주소(slug) 규칙(docs/api/organization.md "slug"). slug는 웹 주소 /organizations/{slug}에 쓴다
// (API로는 /v1/organizations/slug/{slug}로 찾는다). 형식은 DB check(V3__organizations.sql)와 같다
object OrganizationSlug {
    const val MIN_LENGTH = 2
    const val MAX_LENGTH = 40

    // 소문자 a~z·숫자를 하이픈 하나로 잇는다: 하이픈으로 시작·끝나거나 두 번 잇지 않는다
    const val PATTERN = "^[a-z0-9]+(-[a-z0-9]+)*$"

    // 예약어(완전 일치). docs/api/organization.md "slug"의 예약어 표에 같은 목록을 적는다.
    // 웹 주소가 /organizations/{slug}로 나뉘어(2026-11-09 사용자 결정) 웹 최상위 경로와 겹칠까 봐 넣었던 이름은 뺐다(#17).
    // 운영자·공식 계정과 빈 값 표기 묶음은 핸들 예약어(HandleRules.RESERVED)와 같은 목록이다
    private val reserved = setOf(
        // 운영자·공식 계정으로 보일 이름
        "dearby", "wid", "official", "staff", "admin", "administrator", "root", "system", "operator", "moderator",
        "support", "help",
        // 값이 비었을 때 화면에 찍히는 글자와 헷갈릴 이름
        "null", "undefined",
        // 나중에 /organizations 아래 화면으로 올 수 있는 이름(/organizations/new 같은)
        "new", "edit",
    )

    fun isReserved(slug: String): Boolean = slug in reserved
}
