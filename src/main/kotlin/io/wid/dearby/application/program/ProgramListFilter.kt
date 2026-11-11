package io.wid.dearby.application.program

// 운영자용 목록 조건(#182, docs/api/program.md "운영자용 목록"). 기본값은 공개 목록과 같다: 숨기지 않았고 공개(PUBLIC)이며 여는 쪽이 살아 있는 것.
// includeHidden은 숨겼거나 연 사람이 탈퇴한(열리지 않는) 프로그램을, includeLinkOnly는 LINK_ONLY를 더한다. host는 여는 쪽을 가르고
// query는 이름 검색(정리가 끝난 값)이다
data class ProgramListFilter(
    val includeHidden: Boolean = false,
    val includeLinkOnly: Boolean = false,
    val host: ProgramHostType? = null,
    val query: String? = null,
) {
    companion object {
        val PUBLIC = ProgramListFilter()
    }
}

enum class ProgramHostType { ORGANIZATION, USER }
