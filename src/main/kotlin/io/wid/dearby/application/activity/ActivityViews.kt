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
import java.util.Base64
import java.util.UUID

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
    val description: String? = null, // 소개 글
    val descriptionSourceUrl: String? = null, // 소개의 원문 주소
    // 반경 거르기(near · nearOrganizationId)일 때 기준점에서 가장 가까운 활동 위치까지의 거리(m). 아니면 null
    val distanceMeters: Double? = null,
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

// 발견 목록(docs/api/discover.md "발견 목록")의 한 줄이 놓이는 자리: 묶음(0 모집 중, 1 모집 예정, 2 지난 시리즈), 그 묶음의 순서를
// 정하는 값(모집 중은 마감, 모집 예정은 시작 순간, 지난 시리즈는 최근 기수의 기준일을 뒤집은 날이라 오름차순이 최근 순이다), 대표 회차의
// id. 다음 쪽은 이 자리 뒤부터 읽는다(커서)
// distanceMeters는 거리 순(sort=distance)일 때만 있다: 그때 순서는 (지난 시리즈인지, 거리, 묶음, 기준 시각, id)이고 커서에 거리도 넣는다
data class DiscoverPosition(
    val bucket: Int,
    val sortAt: LocalDateTime,
    val activityId: ActivityId,
    val distanceMeters: Double? = null,
) {

    // 주소에 넣는 글(base64url). 클라이언트는 뜻을 읽지 않고 그대로 돌려보낸다
    fun encode(): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(listOfNotNull(bucket, sortAt, activityId, distanceMeters).joinToString("|").toByteArray())

    companion object {
        private const val PARTS = 3
        private const val PARTS_WITH_DISTANCE = 4
        private const val MAX_LENGTH = 200

        // 읽을 수 없는 글이면 null
        @Suppress("TooGenericExceptionCaught", "SwallowedException") // 모양이 틀린 커서는 모두 같은 400이다
        fun decode(cursor: String): DiscoverPosition? = try {
            val parts = String(Base64.getUrlDecoder().decode(cursor.takeIf { it.length <= MAX_LENGTH })).split("|")
            DiscoverPosition(
                parts[0].toInt().also { require(it in 0..2 && parts.size in PARTS..PARTS_WITH_DISTANCE) },
                LocalDateTime.parse(parts[1]),
                UUID.fromString(parts[2]),
                parts.getOrNull(PARTS)?.toDouble()?.also { require(it.isFinite()) },
            )
        } catch (e: RuntimeException) {
            null
        }
    }
}

// 발견 목록의 한 줄: 프로그램 하나의 대표 회차와 그 자리
data class DiscoverRow(val activity: ActivitySummary, val position: DiscoverPosition)

// 발견 목록의 한 쪽: 줄마다 대표 회차, 다음 쪽의 커서(더 없으면 null), 조건에 맞는 줄(프로그램)의 전체 수
data class DiscoverPage(val activities: List<ActivitySummaryView>, val nextCursor: String?, val totalCount: Int)
