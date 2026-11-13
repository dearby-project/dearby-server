package io.wid.dearby.application.program

import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.tag.TagId

// 프로그램 목록과 개수를 모으는 범위(docs/api/program.md, docs/api/region-field.md). 조직 · 지역 · 분야 화면은 같은 틀이라
// 저장소의 목록 · 개수 · 활동 개수가 범위 하나를 받는다
sealed interface ProgramScope {
    // 모든 프로그램(이름 순 목록)
    data object All : ProgramScope

    // 그 조직에 바로 딸린 프로그램(#97). 하위 조직의 프로그램은 넣지 않는다
    data class InOrganization(val organizationId: OrganizationId) : ProgramScope

    // 공개 목록 창(모집 중 · 모집 예정 · 지난 3년의 지난 활동) 안의 활동이 그 시 · 도에 하나라도 있는 프로그램(#106).
    // 활동의 기본 장소나 구분 항목이 덮어쓴 장소 가운데 한 곳이면 된다. 활동 개수는 그 시 · 도의 활동만 센다
    data class InRegion(val code: String) : ProgramScope

    // 그 태그(분야)를 붙인 프로그램(#106). 활동이 없어도 든다
    data class InField(val tagId: TagId) : ProgramScope
}
