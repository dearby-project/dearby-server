package io.wid.dearby.application.program

import io.wid.dearby.application.organization.OrganizationView
import io.wid.dearby.domain.program.Program
import io.wid.dearby.domain.tag.Tag

// 응답에 보여 줄 프로그램: 프로그램과 그것을 여는 조직(보여 줄 로고가 정해진 요약), 붙인 순서의 태그
data class ProgramView(val program: Program, val organization: OrganizationView, val tags: List<Tag>)
