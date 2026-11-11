package io.wid.dearby.application.program

import io.wid.dearby.application.organization.OrganizationDetail
import io.wid.dearby.domain.program.Program
import io.wid.dearby.domain.tag.Tag
import java.time.LocalDate
import java.util.UUID

// 응답에 보여 줄 프로그램: 프로그램과 그것을 여는 조직(보여 줄 로고와 상위 조직 사슬, 사용자가 연 프로그램이면 null), 여는 쪽(host, #117),
// 붙인 순서의 태그, 활동 개수(#97). host가 null이면 연 사람이 탈퇴했거나 프로필이 없다
data class ProgramView(
    val program: Program,
    val organization: OrganizationDetail?,
    val host: ProgramHost?,
    val tags: List<Tag>,
    val activityStats: ProgramActivityStats,
) {
    // 링크(id)로 열리는지: 숨기지 않았고 여는 쪽이 살아 있다. 같은 규칙의 SQL은 adaptor/persistence/ProgramListing.kt다(함께 바꾼다)
    val viewable: Boolean get() = program.hiddenAt == null && host != null
}

// 여는 쪽(docs/api/program.md "여는 쪽(host)"): 조직이면 그 조직의 요약, 사용자면 연 사람의 프로필 요약
data class ProgramHost(
    val type: HostType,
    val id: UUID?, // 조직 id. 사용자는 싣지 않는다(handle로 가리킨다)
    val name: String,
    val logoUrl: String?, // 조직: 보여 줄 로고, 사용자: 프로필 사진 주소
    val brandColor: String?, // 조직만
    val initial: String,
    val handle: String?, // 사용자만
)

enum class HostType { ORGANIZATION, USER }

// 연 사람의 프로필 요약(저장소가 profiles를 읽기만 해서 준다. program은 profile 도메인을 모른다)
data class ProgramOpener(val name: String, val handle: String, val imageKey: String?)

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
