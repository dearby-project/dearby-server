package io.wid.dearby.application.program

// 프로그램 목록의 한 쪽과 전체 수: 목록은 모든 프로그램(이름 순), 조직별 목록은 그 조직에 바로 딸린 프로그램(최근 활동 순)을 센다
data class ProgramPage(val programs: List<ProgramView>, val totalCount: Int)

// 조직별 목록(#97): 쪽과 함께 그 조직에 바로 딸린 모든 프로그램의 활동 개수 합(시안 ⑦의 개수 줄. 쪽의 합이 아니다)
data class OrganizationProgramPage(val page: ProgramPage, val activityCounts: ActivityCounts)
