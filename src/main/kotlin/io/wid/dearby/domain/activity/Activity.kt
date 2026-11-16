package io.wid.dearby.domain.activity

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.program.ProgramId
import java.time.LocalDateTime
import java.time.OffsetDateTime

// 활동: 프로그램의 한 기수·회차(시안 ③·④ 활동 상세, docs/api/activity.md, #95). 프로그램은 id로만 가리키고(activity → program
// 한 방향) 종류·태그·커버는 그 프로그램의 것을 쓴다. 모집 중·모집 예정 같은 상태는 값으로 두지 않는다(기간과 지금 시각으로 정한다).
// 일정(schedules)은 보여 줄 순서대로 든다. 구분(trackGroups, 캠퍼스·트랙)의 항목은 이 값들을 기본값으로 삼아 덮어쓴다(#96).
// 고른 항목으로 최종 값을 정하는 해석(docs/api/activity.md "해석 규칙")은 앱이 각자 하고, 서버도 같은 규칙을 resolve에 한 벌 둔다(#104).
// 불변이고 바꾸기는 메서드가 새 활동으로 돌려준다(#35). 칸 규칙은 init이 보므로 copy로도 어길 수 없다.
// 저장된 행을 읽을 때도 같은 init을 거친다: 규칙을 조일 때는 기존 행을 먼저 맞춘다(안 맞는 행은 조회가 400이 된다)
data class Activity(
    val id: ActivityId,
    val programId: ProgramId,
    val name: String, // "SSAFY 17기"
    val recruitment: MomentRange, // 모집 기간
    val period: MomentRange, // 활동 기간
    val place: Place?,
    val applyUrl: String?, // 신청 링크
    val officialUrl: String?, // 공식 안내
    val eligibility: List<String>, // 자격 카드의 필수 조건 줄들
    val preferredEligibility: List<String>, // 자격 카드의 우대 조건 줄들(#138)
    val fee: String?, // 참여비("무료", "30만 원")
    val benefits: List<String>, // 혜택 낱말들
    val schedules: List<Schedule>, // 기본 일정
    val trackGroups: List<TrackGroup>,
    val joining: Joining = Joining.EXTERNAL, // 참여 방식 · 정원 · 최소 인원(#117)
    val closedAt: OffsetDateTime? = null, // 개설자가 모집을 닫은 시각(#117). 닫으면 모집 상태가 CLOSED다
) {
    init {
        requireValid(isOneLine(name, NAME_MAX_LENGTH), "name")
        requireValid(!recruitment.endsBeforeStart(), "recruitment")
        requireValid(!period.endsBeforeStart(), "period")
        requireValid(applyUrl == null || isUrl(applyUrl), "applyUrl")
        requireValid(officialUrl == null || isUrl(officialUrl), "officialUrl")
        requireValid(isEligibility(eligibility), "eligibility")
        requireValid(isEligibility(preferredEligibility), "preferredEligibility")
        requireValid(fee == null || isOneLine(fee, FEE_MAX_LENGTH), "fee")
        requireValid(
            benefits.size <= MAX_BENEFIT_COUNT && benefits.all { isOneLine(it, BENEFIT_MAX_LENGTH) },
            "benefits",
        )
        requireValid(schedules.size <= MAX_SCHEDULE_COUNT, "schedules")
        requireValid(trackGroups.size <= MAX_TRACK_GROUP_COUNT, "trackGroups")
        requireValid(isDistinct(trackGroups.map { it.name.lowercase() }), "trackGroups.name")
        val tracks = trackGroups.flatMap { it.tracks }
        requireValid(isDistinct(trackGroups.map { it.id } + tracks.map { it.id }), "trackGroups")
        // 기본 일정과 항목 일정은 한 표에 있어 id가 서로 겹칠 수 없다. 선택지도 같다
        val allSchedules = allSchedules()
        requireValid(isDistinct(allSchedules.map { it.id }), "schedules")
        requireValid(isDistinct(allSchedules.flatMap { schedule -> schedule.statusOptions.map { it.id } }), "schedules")
        // 항목 일정이 대신하는 것은 이 활동의 기본 일정이다
        val baseIds = schedules.map { it.id }.toSet()
        requireValid(
            tracks.all { track -> track.overrides.schedules.all { it.replaces == null || it.replaces in baseIds } },
            "trackGroups.tracks.overrides.schedules.replaces",
        )
        requireValid(
            tracks.all { track ->
                track.overrides.skips.all { it in baseIds }
            },
            "trackGroups.tracks.overrides.skips",
        )
        // 짝지은 일정의 항목은 이 활동의 다른 묶음(골라 담기가 아닌)의 항목이고 묶음마다 하나까지다
        val groupOf = trackGroups.flatMap { group -> group.tracks.map { it.id to group } }.toMap()
        requireValid(
            tracks.all { track ->
                track.overrides.schedules.all { trackSchedule ->
                    val groups = trackSchedule.alsoTrackIds.map { groupOf[it] }
                    groups.all { it != null && it.mode != TrackMode.PICK && it != groupOf[track.id] } &&
                        isDistinct(groups.filterNotNull().map { it.id })
                }
            },
            "trackGroups.tracks.overrides.schedules.alsoTrackIds",
        )
    }

    // 기본 일정과 항목 일정 모두(기본 일정 순서, 그다음 묶음·항목 순서)
    fun allSchedules(): List<Schedule> =
        schedules + trackGroups.flatMap { it.tracks }.flatMap { track -> track.overrides.schedules.map { it.schedule } }

    /**
     * 고친 활동(edited)이 사용자가 고른 일정·선택지를 지키는지 본다(2026-11-11 사용자 결정). recorded는 사용자 단계 기록이 고른
     * 선택지 id를 일정마다 모은 것이다(참가 기록, docs/api/participation.md). 고른 사람이 있는 일정은 지울 수 없고, 고른 사람이 있는
     * 선택지는 지우거나 종류를 바꿀 수 없다. 이름(label)과 일정의 제목·날짜는 바꿀 수 있다(기록에 그대로 보인다).
     * 한 번에 하나만 알린다: 이 활동의 일정 순서로 처음 걸린 것
     * @throws ConflictException 고른 사람이 있는 일정을 지울 때(SCHEDULE_IN_USE), 선택지를 지우거나 종류를 바꿀 때(STATUS_OPTION_IN_USE)
     */
    @Throws(ConflictException::class)
    fun requireKeepsRecorded(edited: Activity, recorded: Map<ScheduleId, Set<StatusOptionId>>) {
        val after = edited.allSchedules().associateBy { it.id }
        allSchedules().filter { it.id in recorded }.forEach { before ->
            val schedule = after[before.id] ?: throw ConflictException(
                "고른 사람이 있는 일정은 지울 수 없습니다: ${before.id}",
                "Schedule in use: ${before.id}",
                "SCHEDULE_IN_USE",
            )
            before.statusOptions.filter { it.id in recorded.getValue(before.id) }.forEach { option ->
                if (schedule.statusOptions.none { it.id == option.id && it.kind == option.kind }) {
                    throw ConflictException(
                        "고른 사람이 있는 상태 선택지는 지우거나 종류를 바꿀 수 없습니다: ${option.id}",
                        "Status option in use: ${option.id}",
                        "STATUS_OPTION_IN_USE",
                    )
                }
            }
        }
    }

    // 같은 칸을 서로 다른 묶음의 항목이 덮어쓰는 곳(시안: 어드민 저장 때 충돌 경고). 저장은 막지 않는다.
    // 같은 묶음 안의 항목끼리는 함께 고를 수 없어 충돌이 아니고, 더하는 일정끼리도 충돌이 아니다(모두 더해진다).
    // 순서: 칸(TrackField 순서), 그다음 대신하는 기본 일정(schedules 순서)
    fun trackConflicts(): List<TrackConflict> =
        TrackField.entries.mapNotNull { field -> conflict(field, null) { it.overrides.overrides(field) } } +
            schedules.mapNotNull { base ->
                conflict(null, base.id) { track -> track.overrides.schedules.any { it.replaces == base.id } }
            }

    private fun conflict(field: TrackField?, replaces: ScheduleId?, overrides: (Track) -> Boolean): TrackConflict? {
        val groups = trackGroups.filter { group -> group.tracks.any(overrides) }
        if (groups.size < 2) return null
        return TrackConflict(field, replaces, groups.flatMap { group -> group.tracks.filter(overrides).map { it.id } })
    }

    // 일정이 갈리는 구분: 일정(대신하거나 더하는 항목 일정)이나 활동 기간을 덮어쓰는 항목이 하나라도 있는 묶음. 이 구분을 모두 골라야
    // 선발 과정과 활동 일정의 날짜를 보여 준다(docs/api/participation.md "활동의 타임라인", 계약 "트랙을 골라야 일정이 보입니다").
    // 일정을 적지 않은 구분은 묻지 않는다
    // 짝지은 일정에 든 항목의 묶음도 일정을 가른다("서울 · AI"의 일정이 있으면 과정도 골라야 한다)
    fun scheduleGroups(): List<TrackGroup> {
        val paired = trackGroups.flatMap { it.tracks }
            .flatMap { track -> track.overrides.schedules.flatMap { it.alsoTrackIds } }
            .toSet()
        return trackGroups.filter { group ->
            group.tracks.any {
                it.overrides.schedules.isNotEmpty() || it.overrides.skips.isNotEmpty() ||
                    it.overrides.period != null || it.id in paired
            }
        }
    }

    // 고른 구분 항목으로 해석한 값(docs/api/activity.md "해석 규칙", 앱과 같은 규칙을 서버에 한 벌 둔다: 내 활동, 캘린더 피드, 알림).
    // trackIds 가운데 이 활동에 없는 id는 고르지 않은 것으로 보고, 한 묶음의 항목이 둘 이상이면 그 묶음의 항목 순서로 처음 것만 고른 것으로 본다.
    // 칸마다 그 칸을 덮어쓴 마지막(뒤 묶음) 항목의 값을 통째로 쓰고 없으면 기본값을 쓴다. 일정은 기본 일정의 순서대로, 그 일정을 대신하는
    // 일정 가운데 가장 좁게 짝지은 것(같으면 뒤 묶음의 항목)으로 바꾸고(진 일정은 버린다. 건너뛰는 일정은 없앤다), 고른 조합에 맞는
    // 더하는 일정을 묶음 순서대로 뒤에 붙인다. 짝지은 일정은 그 항목들을 모두 골랐을 때만 맞는다
    fun resolve(trackIds: Collection<TrackId>): ResolvedActivity {
        val ids = trackIds.toSet()
        val chosen = trackGroups.mapNotNull { group -> group.tracks.firstOrNull { it.id in ids } }
        val overrides = chosen.map { it.overrides }
        // 고른 조합에 맞는 항목 일정만 본다: 짝지은 일정은 그 항목들을 모두 골랐을 때만 맞는다
        val applicable = chosen.map { track ->
            track to track.overrides.schedules.filter { ids.containsAll(it.alsoTrackIds) }
        }
        val replaced = schedules.flatMap { base -> replacement(base, applicable) ?: listOf(base) }
        val added = applicable.flatMap { (_, trackSchedules) -> trackSchedules.filter { it.replaces == null } }
        return ResolvedActivity(
            tracks = chosen,
            place = overrides.mapNotNull { it.place }.lastOrNull() ?: place,
            eligibility = overrides.mapNotNull { it.eligibility }.lastOrNull() ?: eligibility,
            preferredEligibility = overrides.mapNotNull {
                it.preferredEligibility
            }.lastOrNull() ?: preferredEligibility,
            fee = overrides.mapNotNull { it.fee }.lastOrNull() ?: fee,
            benefits = overrides.mapNotNull { it.benefits }.lastOrNull() ?: benefits,
            period = overrides.mapNotNull { it.period }.lastOrNull() ?: period,
            schedules = replaced + added.map { it.schedule },
        )
    }

    // 기본 일정 base 자리에 들어갈 일정들. 그 자리를 바꾸는 항목이 없으면 null(기본 일정 그대로)이다.
    // 가장 좁게 짝지은 일정을 쓰고(짝 > 항목 하나), 좁기가 같으면 뒤 묶음의 항목이 이긴다. 대신하는 일정이 없고 건너뛰기만 있는 항목은
    // 항목 하나짜리 빈 대신하기다(그 단계가 없어진다)
    private fun replacement(base: Schedule, applicable: List<Pair<Track, List<TrackSchedule>>>): List<Schedule>? =
        applicable.mapNotNull { (track, trackSchedules) ->
            val replacing = trackSchedules.filter { it.replaces == base.id }
            val narrowest = replacing.maxOfOrNull { it.narrowness }
            when {
                narrowest != null -> narrowest to replacing.filter { it.narrowness == narrowest }.map { it.schedule }
                base.id in track.overrides.skips -> 1 to emptyList()
                else -> null
            }
        }.withIndex().maxWithOrNull(compareBy({ it.value.first }, { it.index }))?.value?.second

    // 값을 모두 바꾼 활동(전체 바꾸기). 만들 때와 같은 규칙으로 정리한다. 다른 프로그램으로 옮기는 것도 된다.
    // schedules에서 이 활동의 일정과 id가 같은 것은 그 일정을 고친 것이고, 나머지는 새 일정이며, 빠진 일정은 지워진다
    fun edit(
        programId: ProgramId,
        name: String,
        recruitment: MomentRange,
        period: MomentRange,
        place: Place?,
        applyUrl: String?,
        officialUrl: String?,
        eligibility: List<String>,
        preferredEligibility: List<String>,
        fee: String?,
        benefits: List<String>,
        schedules: List<Schedule>,
        trackGroups: List<TrackGroup>,
        joining: Joining,
    ): Activity = create(
        id,
        programId,
        name,
        recruitment,
        period,
        place,
        applyUrl,
        officialUrl,
        eligibility,
        preferredEligibility,
        fee,
        benefits,
        schedules,
        trackGroups,
        joining,
    ).copy(closedAt = closedAt)

    // 모집을 닫은 활동. 이미 닫았으면 그대로다(닫은 시각을 바꾸지 않는다)
    fun close(at: OffsetDateTime): Activity = if (closedAt != null) this else copy(closedAt = at)

    // 다시 연 활동. 모집 상태는 다시 모집 기간으로 정한다
    fun reopen(): Activity = copy(closedAt = null)

    // 지금의 모집 상태(닫았으면 CLOSED)
    fun recruitmentStatus(now: LocalDateTime) = RecruitmentStatus.of(recruitment, now, closedAt != null)

    companion object {
        // 요청 DTO의 형식 검사도 이 값을 쓴다(인가보다 먼저 400)
        const val NAME_MAX_LENGTH = 100 // activities.name
        const val URL_MAX_LENGTH = 500 // activities.apply_url·official_url
        const val URL_PATTERN = "^https://[^\\s\\p{Cntrl}]+$" // 공백과 제어 문자(DB가 받지 않는 NUL 포함)가 없는 https 주소
        const val MAX_ELIGIBILITY_COUNT = 20
        const val ELIGIBILITY_MAX_LENGTH = 100 // activities.eligibility·preferred_eligibility의 한 줄
        const val FEE_MAX_LENGTH = 50 // activities.fee
        const val MAX_BENEFIT_COUNT = 10
        const val BENEFIT_MAX_LENGTH = 30 // activities.benefits의 한 낱말
        const val MAX_SCHEDULE_COUNT = 50
        const val MAX_TRACK_GROUP_COUNT = 5

        private val URL = Regex(URL_PATTERN)

        // 새 활동. 글 칸은 한글을 조합형(NFC)으로 맞추고 앞뒤 공백을 지운다(참여비가 비면 없는 것으로). id는 application이 정한다
        fun create(
            id: ActivityId,
            programId: ProgramId,
            name: String,
            recruitment: MomentRange,
            period: MomentRange,
            place: Place?,
            applyUrl: String?,
            officialUrl: String?,
            eligibility: List<String>,
            preferredEligibility: List<String>,
            fee: String?,
            benefits: List<String>,
            schedules: List<Schedule>,
            trackGroups: List<TrackGroup>,
            joining: Joining = Joining.EXTERNAL,
        ) = Activity(
            id = id,
            programId = programId,
            name = cleaned(name),
            recruitment = recruitment,
            period = period,
            place = place,
            applyUrl = applyUrl,
            officialUrl = officialUrl,
            eligibility = eligibility.map(::cleaned),
            preferredEligibility = preferredEligibility.map(::cleaned),
            fee = fee?.let(::cleaned)?.ifEmpty { null },
            benefits = benefits.map(::cleaned),
            schedules = schedules,
            trackGroups = trackGroups,
            joining = joining,
        )

        internal fun isUrl(url: String) = url.length <= URL_MAX_LENGTH && URL.matches(url)

        // 자격 줄 목록(필수·우대 같은 규칙): MAX_ELIGIBILITY_COUNT줄까지, 줄마다 ELIGIBILITY_MAX_LENGTH자까지의 한 줄
        private fun isEligibility(lines: List<String>) =
            lines.size <= MAX_ELIGIBILITY_COUNT && lines.all { isOneLine(it, ELIGIBILITY_MAX_LENGTH) }
    }
}
