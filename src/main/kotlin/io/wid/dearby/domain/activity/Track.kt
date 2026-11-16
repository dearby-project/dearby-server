package io.wid.dearby.domain.activity

import java.util.UUID

typealias TrackGroupId = UUID
typealias TrackId = UUID

// 구분 묶음(시안 ③·③-c·③-e, docs/api/activity.md "구분"): 활동 안에서 지원자가 하나씩 고르는 갈래의 묶음
// (SSAFY의 캠퍼스·트랙). 화면에는 name을 그대로 보이고 label은 묶음의 종류다. 묶음의 순서가 해석의 순서다
// (같은 칸을 덮어쓰면 뒤 묶음이 이긴다). mode는 참가자의 항목을 정하는 방식이다. id는 활동을 고쳐도 그대로다.
// 불변이고 규칙은 init이 본다(#35)
data class TrackGroup(
    val id: TrackGroupId,
    val label: TrackGroupLabel,
    val name: String, // "캠퍼스"
    val icon: TrackGroupIcon?,
    val tracks: List<Track>,
    val mode: TrackMode = TrackMode.APPLY,
    // 다른 트랙의 일정 가리기(계약 "일정과 시간표 항목의 대상"): 켜면 확정된 참가자에게 공통과 자기 트랙의 것만 보인다.
    // 참가자가 트랙에 속하는 구분(APPLY · ASSIGN)에만 있다. 활동 본문(PUT)이 아니라 트랙 설정 주소로 바꾼다(TrackGroupSetting.kt)
    val hideOtherTracks: Boolean = false,
) {
    init {
        requireValid(isOneLine(name, NAME_MAX_LENGTH), "trackGroups.name")
        requireValid(tracks.size in 1..MAX_TRACK_COUNT, "trackGroups.tracks")
        requireValid(isDistinct(tracks.map { it.name.lowercase() }), "trackGroups.tracks.name")
        requireValid(!hideOtherTracks || mode != TrackMode.PICK, "trackGroups.hideOtherTracks")
        // 트랙별 정원은 "지원할 때 고름" 구분에만 둔다(계약 "트랙마다 정원을 둘 수 있습니다")
        requireValid(mode == TrackMode.APPLY || tracks.all { it.capacity == null }, "trackGroups.tracks.capacity")
    }

    companion object {
        // 요청 DTO의 형식 검사도 이 값을 쓴다(인가보다 먼저 400)
        const val NAME_MAX_LENGTH = 20 // activity_track_groups.name
        const val MAX_TRACK_COUNT = 20

        // 이름을 정리한 묶음(NFC, 앞뒤 공백). id는 application이 정한다
        fun create(
            id: TrackGroupId,
            label: TrackGroupLabel,
            name: String,
            icon: TrackGroupIcon?,
            tracks: List<Track>,
            mode: TrackMode = TrackMode.APPLY,
            hideOtherTracks: Boolean = false,
        ) = TrackGroup(id, label, cleaned(name), icon, tracks, mode, hideOtherTracks)
    }
}

// 구분 항목: 묶음 안의 고를 수 있는 값 하나("서울", "피지컬 AI"). 필요한 칸만 활동의 기본값을 덮어쓴다
// capacity는 트랙별 정원(확정된 참가자 수, 계약 "트랙마다 정원")이고 없으면 제한 없음이다. 활동 정원(Joining.capacity)과 따로 본다
data class Track(val id: TrackId, val name: String, val overrides: TrackOverrides, val capacity: Int? = null) {
    init {
        requireValid(isOneLine(name, NAME_MAX_LENGTH), "trackGroups.tracks.name")
        requireValid(capacity == null || capacity in 1..Joining.MAX_CAPACITY, "trackGroups.tracks.capacity")
    }

    companion object {
        const val NAME_MAX_LENGTH = 30 // activity_tracks.name

        fun create(id: TrackId, name: String, overrides: TrackOverrides, capacity: Int? = null) =
            Track(id, cleaned(name), overrides, capacity)
    }
}

// 항목의 덮어쓰기. null인 칸은 덮어쓰지 않는다(활동의 기본값을 따른다). 덮어쓴 값은 통째로 바뀐다(장소의 일부 칸만,
// 목록에 더하기는 없다). 덮어쓴 값은 비어 있지 않다: 빈 값은 create가 null(덮어쓰지 않음)로 맞추므로 "없음으로 덮어쓰기"는 없다.
// 일정은 여기 없다: 항목의 일정은 그 항목을 붙인 일정그룹(ScheduleGroup)에 있고 기본 일정에 더해진다
data class TrackOverrides(
    val place: Place?,
    val eligibility: List<String>?,
    val preferredEligibility: List<String>?,
    val fee: String?,
    val benefits: List<String>?,
    val period: MomentRange?,
) {
    init {
        requireValid(
            eligibility == null ||
                isLines(eligibility, Activity.MAX_ELIGIBILITY_COUNT, Activity.ELIGIBILITY_MAX_LENGTH),
            "trackGroups.tracks.overrides.eligibility",
        )
        requireValid(
            preferredEligibility == null ||
                isLines(preferredEligibility, Activity.MAX_ELIGIBILITY_COUNT, Activity.ELIGIBILITY_MAX_LENGTH),
            "trackGroups.tracks.overrides.preferredEligibility",
        )
        requireValid(
            fee == null || isOneLine(fee, Activity.FEE_MAX_LENGTH),
            "trackGroups.tracks.overrides.fee",
        )
        requireValid(
            benefits == null ||
                isLines(benefits, Activity.MAX_BENEFIT_COUNT, Activity.BENEFIT_MAX_LENGTH),
            "trackGroups.tracks.overrides.benefits",
        )
        requireValid(
            period == null || (period != MomentRange.UNKNOWN && !period.endsBeforeStart()),
            "trackGroups.tracks.overrides.period",
        )
    }

    // 그 칸을 덮어쓰는지(충돌 경고에 쓴다)
    fun overrides(field: TrackField): Boolean = when (field) {
        TrackField.PLACE -> place != null
        TrackField.ELIGIBILITY -> eligibility != null
        TrackField.PREFERRED_ELIGIBILITY -> preferredEligibility != null
        TrackField.FEE -> fee != null
        TrackField.BENEFITS -> benefits != null
        TrackField.PERIOD -> period != null
    }

    companion object {
        const val MAX_SCHEDULE_COUNT = 10 // 옛 모양의 본문(overrides.schedules)이 한 항목에 받는 일정 수

        // 글 칸을 정리하고(NFC, 앞뒤 공백) 빈 값을 null로 맞춘 덮어쓰기: 참여비 빈 글자, 빈 자격(필수·우대)·혜택 목록,
        // 시작과 끝을 모두 모르는 기간은 덮어쓰지 않는 것이다(장소는 Place.create가 이미 null로 맞춘다)
        fun create(
            place: Place?,
            eligibility: List<String>?,
            preferredEligibility: List<String>?,
            fee: String?,
            benefits: List<String>?,
            period: MomentRange?,
        ) = TrackOverrides(
            place = place,
            eligibility = eligibility?.map(::cleaned)?.ifEmpty { null },
            preferredEligibility = preferredEligibility?.map(::cleaned)?.ifEmpty { null },
            fee = fee?.let(::cleaned)?.ifEmpty { null },
            benefits = benefits?.map(::cleaned)?.ifEmpty { null },
            period = period?.takeIf { it != MomentRange.UNKNOWN },
        )
    }
}

// 참가자의 항목을 정하는 방식(계약 "참가자의 트랙을 정하는 방식"). DB(activity_track_groups.mode)·JSON에 이름 그대로 쓴다
enum class TrackMode {
    PICK, // 골라 담기: 참가자는 어느 항목에도 속하지 않는다. 시간대마다 시간표 항목을 골라 담는다(컨퍼런스의 트랙)
    APPLY, // 지원할 때 고름: 지원자가 항목 하나를 고른다(캠퍼스)
    ASSIGN, // 호스트가 배정: 호스트가 참가자를 항목에 넣는다(반)
}

// 고른 항목으로 해석한 활동의 값(Activity.resolve). tracks는 고른 것으로 본 항목(묶음 순서, 묶음마다 하나까지)이다.
// schedules는 기본 일정과 고른 항목에 맞는 모든 일정그룹의 일정을 더한 것이고, stages는 그 선발 일정을 단계로 묶은 것이다
data class ResolvedActivity(
    val tracks: List<Track>,
    val place: Place?,
    val eligibility: List<String>,
    val preferredEligibility: List<String>,
    val fee: String?,
    val benefits: List<String>,
    val period: MomentRange,
    val schedules: List<Schedule>,
    val stages: List<SelectionStage>,
)

// 항목이 통째로 덮어쓰는 칸(일정 밖). key는 JSON의 칸 이름이다(trackConflicts.field)
enum class TrackField(val key: String) {
    PLACE("place"),
    ELIGIBILITY("eligibility"), // 필수 조건
    PREFERRED_ELIGIBILITY("preferredEligibility"), // 우대 조건(#138). 필수 조건과 따로 덮어쓴다
    FEE("fee"),
    BENEFITS("benefits"),
    PERIOD("period"),
}

// 같은 칸을 서로 다른 묶음의 항목이 덮어쓰는 것(시안: 어드민 저장 때 충돌 경고. 저장은 막지 않는다).
// trackIds는 그 칸을 덮어쓰는 항목들(묶음 순서, 묶음 안 순서)이고 둘 이상 고르면 묶음 순서상 뒤 묶음의 항목이 이긴다.
// 일정은 더하기만 하므로(ScheduleGroup) 충돌이 없다
data class TrackConflict(val field: TrackField, val trackIds: List<TrackId>)

// 묶음의 종류. DB(activity_track_groups.label)·JSON에 이름 그대로 쓴다
enum class TrackGroupLabel {
    TRACK, // 트랙
    FIELD, // 분야
    JOB_FAMILY, // 직군
    REGION, // 지역
    CUSTOM, // 그 밖(이름은 name)
}

// 묶음의 아이콘 키(시안의 추천 아이콘). 앱이 SF Symbol·Material 아이콘으로 바꿔 그린다.
// DB(activity_track_groups.icon)·JSON에 이름 그대로 쓴다
enum class TrackGroupIcon {
    FORK, // 갈림길
    LAYERS, // 겹친 층
    BRIEFCASE, // 서류 가방
    PIN, // 핀(지역)
    SCHOOL, // 학교(캠퍼스)
    BOOK, // 책
}

// 비지 않은 글 줄 목록(덮어쓴 자격(필수·우대)·혜택): maxCount개까지, 줄마다 maxLength자까지의 한 줄
private fun isLines(lines: List<String>, maxCount: Int, maxLength: Int) =
    lines.size in 1..maxCount && lines.all { isOneLine(it, maxLength) }
