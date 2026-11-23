package io.wid.dearby.application.program

import io.wid.dearby.application.organization.OrganizationView
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.tag.Tag

// 프로그램 목록의 한 쪽과 전체 수: 목록은 모든 프로그램(이름 순), 조직 · 지역 · 분야별 목록은 그 범위의 프로그램(최근 활동 순)을 센다
data class ProgramPage(val programs: List<ProgramView>, val totalCount: Int)

// 조직(#97) · 지역 · 분야(#106)별 목록: 쪽과 함께 그 범위의 모든 프로그램의 활동 개수 합(시안 ⑦ · ⑦-R · ⑦-F의 개수 줄.
// 쪽의 합이 아니다). 지역은 그 시 · 도의 활동만 센다(ProgramScope.InRegion)
data class ProgramGroupPage(val page: ProgramPage, val activityCounts: ActivityCounts)

// 지역 목록 · 머리의 한 줄(#106): 시 · 도 코드(Regions.CODES)와 그 지역의 공개 프로그램 수
data class RegionSummary(val code: String, val programCount: Int)

// 분야 목록 · 머리의 한 줄(#106): 분야인 태그와 그 태그를 붙인 공개 프로그램 수. recruitingProgramCount는 발견의 분야 칩에서만
// 있다(모집 중이거나 모집 예정인 활동이 있는 프로그램 수, 2026-11-24)
data class FieldSummary(val tag: Tag, val programCount: Int, val recruitingProgramCount: Int? = null)

// 발견의 분야 칩 하나의 수(docs/api/discover.md "분야"): listed는 그 분야로 거른 발견 목록의 줄 수(지난 시리즈 포함),
// recruiting은 그 가운데 모집 중이거나 모집 예정인 활동이 있는 프로그램 수
data class DiscoverFieldCounts(val listed: Int, val recruiting: Int)

// 발견의 조직 한 줄(docs/api/discover.md "조직"): 공개 프로그램의 모집 중이거나 모집 예정인 활동이 있는 조직과 그 활동 · 프로그램 수
data class RecruitingOrganization(val organizationId: OrganizationId, val activityCount: Int, val programCount: Int)

data class RecruitingOrganizationView(val organization: OrganizationView, val activityCount: Int, val programCount: Int)

data class RecruitingOrganizationPage(val organizations: List<RecruitingOrganizationView>, val totalCount: Int)
