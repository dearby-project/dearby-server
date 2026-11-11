package io.wid.dearby.application.activity

import io.wid.dearby.application.program.ProgramView
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.JoinMode
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.activity.TrackGroupIcon
import io.wid.dearby.domain.activity.TrackGroupId
import io.wid.dearby.domain.activity.TrackGroupLabel
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.program.ProgramId
import java.time.LocalDateTime
import java.time.OffsetDateTime

// 응답에 보여 줄 활동: 활동과 그 프로그램(조직 사슬·개수가 붙은 요약), 지금 시각의 모집 상태(#97)
data class ActivityView(val activity: Activity, val program: ProgramView, val recruitmentStatus: RecruitmentStatus)

// 한 프로그램에 딸린 활동 목록(관리 목록)의 한 쪽과 그 프로그램의 전체 활동 수
data class ActivityPage(val activities: List<ActivityView>, val totalCount: Int)

// 공개 목록(GET /v1/activities)의 한 행에 쓰는 활동의 일부(#97). 일정·자격·참여비·혜택·링크는 읽지 않는다.
// 구분은 묶음과 항목 이름, 항목이 덮어쓴 장소만 든다(홈 행의 "캠퍼스별로 달라요"·"서울 외 4곳"을 화면이 만든다).
// 저장된 행을 그대로 옮긴 읽기 모양이라 Activity의 규칙을 다시 보지 않는다
data class ActivitySummary(
    val id: ActivityId,
    val programId: ProgramId,
    val name: String,
    val recruitment: MomentRange,
    val period: MomentRange,
    val place: Place?,
    val trackGroups: List<TrackGroupSummary>,
    val joinMode: JoinMode, // 참여 방식(#117)
    val capacity: Int?, // 정원(앱 참여에만)
    val closedAt: OffsetDateTime?, // 개설자가 닫은 시각(#117)
) {
    // 지금의 모집 상태(닫았으면 CLOSED, Activity.recruitmentStatus와 같다)
    fun recruitmentStatus(now: LocalDateTime) = RecruitmentStatus.of(recruitment, now, closedAt != null)
}

data class TrackGroupSummary(
    val id: TrackGroupId,
    val label: TrackGroupLabel,
    val name: String,
    val icon: TrackGroupIcon?,
    val tracks: List<TrackSummary>,
)

// 항목 이름과 덮어쓴 장소(덮어쓰지 않으면 null)
data class TrackSummary(val id: TrackId, val name: String, val place: Place?)

data class ActivitySummaryView(
    val activity: ActivitySummary,
    val program: ProgramView,
    val recruitmentStatus: RecruitmentStatus,
)

// 공개 목록의 한 쪽과 조건에 맞는 전체 수
data class ActivitySummaryPage(val activities: List<ActivitySummaryView>, val totalCount: Int)
