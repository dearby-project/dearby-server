package io.wid.dearby.application.activity

import io.wid.dearby.application.program.ProgramListFilter

// 운영자용 활동 목록 조건(#182, docs/api/activity.md "운영자용 조건"). 기본값은 공개 목록과 같다.
// programs는 활동이 딸린 프로그램의 조건(숨김 · LINK_ONLY · 여는 쪽, query는 쓰지 않는다)이고 programId 없이 부를 때만 본다.
// query는 활동 이름 검색(정리가 끝난 값), includeClosed는 지난 3년 밖의 닫힌 활동까지 넣는다.
// queryProgramName이면 query를 프로그램(시리즈) 이름에서도 찾는다(지난 활동 추가의 검색, includeEnded)
data class ActivityBrowseFilter(
    val programs: ProgramListFilter = ProgramListFilter.PUBLIC,
    val query: String? = null,
    val includeClosed: Boolean = false,
    val queryProgramName: Boolean = false,
    val location: ActivityLocationFilter = ActivityLocationFilter.NONE, // 위치 거르기 · 거리 순(지역 색인)
) {
    companion object {
        val PUBLIC = ActivityBrowseFilter()
    }
}
