package io.wid.dearby.application.program

// 이름 순 프로그램 목록의 한 쪽과 전체 수: 목록은 모든 프로그램, 조직별 목록은 그 조직에 바로 딸린 프로그램을 센다
data class ProgramPage(val programs: List<ProgramView>, val totalCount: Int)
