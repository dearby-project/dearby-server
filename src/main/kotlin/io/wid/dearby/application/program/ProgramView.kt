package io.wid.dearby.application.program

import io.wid.dearby.application.organization.OrganizationDetail
import io.wid.dearby.domain.program.Program
import io.wid.dearby.domain.tag.Tag
import java.time.LocalDate

// 응답에 보여 줄 프로그램: 프로그램과 그것을 여는 조직(보여 줄 로고와 상위 조직 사슬), 붙인 순서의 태그, 활동 개수(#97)
data class ProgramView(
    val program: Program,
    val organization: OrganizationDetail,
    val tags: List<Tag>,
    val activityStats: ProgramActivityStats,
)

// 활동 개수(docs/api/activity.md "모집 상태"): 모집 중, 모집 예정, 그 밖(지난 3년 안. 공개 목록의 CLOSED 묶음과 같은 것을 센다).
// program은 activity를 모르므로 activity의 타입을 쓰지 않고 수만 든다. 세는 것은 저장소가 activities 표를 읽기만 해서 한다
data class ActivityCounts(val open: Int, val upcoming: Int, val closed: Int) {
    companion object {
        val NONE = ActivityCounts(0, 0, 0)
    }
}

// 한 프로그램의 활동 개수와 가장 늦은 활동 기준일(미래 포함, 활동이 없거나 날짜가 하나도 없으면 null)
data class ProgramActivityStats(val counts: ActivityCounts, val latestActivityDate: LocalDate?) {
    companion object {
        val NONE = ProgramActivityStats(ActivityCounts.NONE, null)
    }
}
