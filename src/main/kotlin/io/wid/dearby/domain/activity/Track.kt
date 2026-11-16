package io.wid.dearby.domain.activity

import java.util.UUID

typealias TrackGroupId = UUID
typealias TrackId = UUID

// 구분 묶음(시안 ③·③-c·③-e, docs/api/activity.md "구분"): 활동 안에서 지원자가 하나씩 고르는 갈래의 묶음
// (SSAFY의 캠퍼스·트랙). 화면에는 name을 그대로 보이고 label은 묶음의 종류다. 묶음의 순서가 해석의 순서다
// (같은 칸을 덮어쓰면 뒤 묶음이 이긴다). id는 활동을 고쳐도 그대로다. 불변이고 규칙은 init이 본다(#35)
data class TrackGroup(
    val id: TrackGroupId,
    val label: TrackGroupLabel,
    val name: String, // "캠퍼스"
    val icon: TrackGroupIcon?,
    val tracks: List<Track>,
    val mode: TrackMode = TrackMode.APPLY, // 참가자의 항목을 정하는 방식
) {
    init {
        requireValid(isOneLine(name, NAME_MAX_LENGTH), "trackGroups.name")
        requireValid(tracks.size in 1..MAX_TRACK_COUNT, "trackGroups.tracks")
        requireValid(isDistinct(tracks.map { it.name.lowercase() }), "trackGroups.tracks.name")
        // 골라 담기 구분의 항목은 참가자가 속하지 않아 그 항목의 일정이 없다(시간표 항목의 대상으로만 쓴다)
        requireValid(
            mode != TrackMode.PICK || tracks.all { it.overrides.schedules.isEmpty() && it.overrides.skips.isEmpty() },
            "trackGroups.tracks.overrides.schedules",
        )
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
        ) = TrackGroup(id, label, cleaned(name), icon, tracks, mode)
    }
}

// 구분 항목: 묶음 안의 고를 수 있는 값 하나("서울", "피지컬 AI"). 필요한 칸만 활동의 기본값을 덮어쓴다
data class Track(val id: TrackId, val name: String, val overrides: TrackOverrides) {
    init {
        requireValid(isOneLine(name, NAME_MAX_LENGTH), "trackGroups.tracks.name")
    }

    companion object {
        const val NAME_MAX_LENGTH = 30 // activity_tracks.name

        fun create(id: TrackId, name: String, overrides: TrackOverrides) = Track(id, cleaned(name), overrides)
    }
}

// 항목의 덮어쓰기. null인 칸은 덮어쓰지 않는다(활동의 기본값을 따른다). 덮어쓴 값은 통째로 바뀐다(장소의 일부 칸만,
// 목록에 더하기는 없다). 덮어쓴 값은 비어 있지 않다: 빈 값은 create가 null(덮어쓰지 않음)로 맞추므로 "없음으로 덮어쓰기"는 없다.
// 일정은 다르다: 항목 일정은 기본 일정에 더해지거나(replaces가 null) 기본 일정 하나를 대신한다
data class TrackOverrides(
    val place: Place?,
    val eligibility: List<String>?,
    val preferredEligibility: List<String>?,
    val fee: String?,
    val benefits: List<String>?,
    val period: MomentRange?,
    val schedules: List<TrackSchedule>,
    val skips: List<ScheduleId> = emptyList(), // 이 항목을 고르면 없어지는 기본 일정(건너뛰는 단계)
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
        requireValid(
            schedules.size <= MAX_SCHEDULE_COUNT,
            "trackGroups.tracks.overrides.schedules",
        )
        requireValid(isDistinct(skips), "trackGroups.tracks.overrides.skips")
    }

    // 그 기본 일정을 대신하는 일정들(항목 안의 순서). 없으면 빈 목록
    fun replacing(base: ScheduleId): List<Schedule> = schedules.filter { it.replaces == base }.map { it.schedule }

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
        const val MAX_SCHEDULE_COUNT = 10

        // 글 칸을 정리하고(NFC, 앞뒤 공백) 빈 값을 null로 맞춘 덮어쓰기: 참여비 빈 글자, 빈 자격(필수·우대)·혜택 목록,
        // 시작과 끝을 모두 모르는 기간은 덮어쓰지 않는 것이다(장소는 Place.create가 이미 null로 맞춘다)
        fun create(
            place: Place?,
            eligibility: List<String>?,
            preferredEligibility: List<String>?,
            fee: String?,
            benefits: List<String>?,
            period: MomentRange?,
            schedules: List<TrackSchedule>,
            skips: List<ScheduleId> = emptyList(),
        ) = TrackOverrides(
            place = place,
            eligibility = eligibility?.map(::cleaned)?.ifEmpty { null },
            preferredEligibility = preferredEligibility?.map(::cleaned)?.ifEmpty { null },
            fee = fee?.let(::cleaned)?.ifEmpty { null },
            benefits = benefits?.map(::cleaned)?.ifEmpty { null },
            period = period?.takeIf { it != MomentRange.UNKNOWN },
            schedules = schedules,
            skips = skips,
        )
    }
}

// 항목의 일정 하나. replaces는 그 항목을 고르면 이 일정이 대신하는 기본 일정의 id다(null이면 기본 일정에 더한다).
// 한 항목의 여러 일정이 같은 기본 일정을 대신할 수 있다(그 자리에 차례로 들어간다)
// alsoTrackIds는 짝지은 일정이다: 이 항목과 함께 그 항목들(다른 묶음의 항목, 묶음마다 하나까지)도 골라야 이 일정이 쓰인다
// ("서울 캠퍼스 · AI 과정"의 면접). 비면 이 항목 하나의 일정이다
data class TrackSchedule(
    val schedule: Schedule,
    val replaces: ScheduleId?,
    val alsoTrackIds: List<TrackId> = emptyList(),
) {
    // 몇 개의 항목을 짝지었는지(많을수록 좁다). 같은 기본 일정에 맞는 일정이 여럿이면 가장 좁은 것을 쓴다
    val narrowness: Int get() = 1 + alsoTrackIds.size
}

// 참가자의 항목을 정하는 방식(계약 "참가자의 트랙을 정하는 방식"). DB(activity_track_groups.mode)·JSON에 이름 그대로 쓴다
enum class TrackMode {
    PICK, // 골라 담기: 참가자는 어느 항목에도 속하지 않는다. 시간대마다 시간표 항목을 골라 담는다(컨퍼런스의 트랙)
    APPLY, // 지원할 때 고름: 지원자가 항목 하나를 고른다(캠퍼스)
    ASSIGN, // 호스트가 배정: 호스트가 참가자를 항목에 넣는다(반)
}

// 고른 항목으로 해석한 활동의 값(Activity.resolve). tracks는 고른 것으로 본 항목(묶음 순서, 묶음마다 하나까지)이다.
// 일정의 id는 낸 일정의 것이다: 대신한 자리에는 항목 일정의 id가 실리고 대신당한 기본 일정의 id는 빠진다
data class ResolvedActivity(
    val tracks: List<Track>,
    val place: Place?,
    val eligibility: List<String>,
    val preferredEligibility: List<String>,
    val fee: String?,
    val benefits: List<String>,
    val period: MomentRange,
    val schedules: List<Schedule>,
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
// field가 null이면 일정이고 replaces가 그 기본 일정이다. trackIds는 그 칸을 덮어쓰는 항목들(묶음 순서, 묶음 안 순서)이고
// 둘 이상 고르면 묶음 순서상 뒤 묶음의 항목이 이긴다
data class TrackConflict(val field: TrackField?, val replaces: ScheduleId?, val trackIds: List<TrackId>)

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
