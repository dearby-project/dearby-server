package io.wid.dearby.domain.activity

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.program.ProgramId
import java.time.LocalDateTime
import java.time.OffsetDateTime

// 활동: 프로그램의 한 기수·회차(시안 ③·④ 활동 상세, docs/api/activity.md, #95). 프로그램은 id로만 가리키고(activity → program
// 한 방향) 종류·태그·커버는 그 프로그램의 것을 쓴다. 모집 중·모집 예정 같은 상태는 값으로 두지 않는다(기간과 지금 시각으로 정한다).
// 구분(trackGroups, 캠퍼스·트랙)의 항목은 장소 · 자격 · 참여비 · 혜택 · 활동 기간을 기본값으로 삼아 덮어쓴다(#96).
// 일정은 일정그룹(scheduleGroups)에 든다: 항목을 붙이지 않은 그룹이 기본 일정이고 항목을 붙인 그룹은 그 항목의 사람에게 더해진다
// (계약 "트랙마다 다른 선발 과정", 덮어쓰기 없음). 선발 단계(stages)는 공통 과정의 순서와 이름이고 선발 일정이 단계를 가리킨다.
// 고른 항목으로 최종 값을 정하는 해석(docs/api/activity.md "해석 규칙")은 resolve 한 곳에 둔다(타임라인, 내 활동, 캘린더 피드).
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
    val scheduleGroups: List<ScheduleGroup>, // 일정그룹(순서가 합친 일정의 순서다)
    val trackGroups: List<TrackGroup>,
    val stages: List<StageDefinition> = emptyList(), // 선발 단계(없으면 선발 일정의 순서와 통과 선택지로 묶는다)
    val joining: Joining = Joining.EXTERNAL, // 참여 방식 · 정원 · 최소 인원(#117)
    val closedAt: OffsetDateTime? = null, // 개설자가 모집을 닫은 시각(#117). 닫으면 모집 상태가 CLOSED다
    val description: String? = null, // 소개 글(여러 줄). 없으면 null
    val descriptionSourceUrl: String? = null, // 소개를 원문에서 요약했을 때 그 원문 주소
    // 접속 링크 "모두에게 공개"(계약 "장소와 온라인"). 끄면(기본) 링크는 확정된 참가자에게만 보인다(LinkViewer.kt)
    val onlineLinksPublic: Boolean = false,
    // 자동 수집의 출처(계약 02 "수집한 정보"의 출처 링크 · 수집한 날짜). 수집 반영만 쓰고 활동 본문에는 없다: 고치기는 이 칸을 저장하지 않고
    // 읽을 때 붙는다. 수집하지 않은 활동은 null
    val collectionSource: CollectionSource? = null,
) {
    init {
        requireValid(isOneLine(name, NAME_MAX_LENGTH), "name")
        requireValid(!recruitment.endsBeforeStart(), "recruitment")
        requireValid(!period.endsBeforeStart(), "period")
        requireValid(applyUrl == null || isUrl(applyUrl), "applyUrl")
        requireValid(officialUrl == null || isUrl(officialUrl), "officialUrl")
        requireValid(description == null || isDescription(description), "description")
        requireValid(descriptionSourceUrl == null || isUrl(descriptionSourceUrl), "descriptionSourceUrl")
        requireValid(descriptionSourceUrl == null || description != null, "descriptionSourceUrl")
        requireValid(isEligibility(eligibility), "eligibility")
        requireValid(isEligibility(preferredEligibility), "preferredEligibility")
        requireValid(fee == null || isOneLine(fee, FEE_MAX_LENGTH), "fee")
        requireValid(
            benefits.size <= MAX_BENEFIT_COUNT && benefits.all { isOneLine(it, BENEFIT_MAX_LENGTH) },
            "benefits",
        )
        requireValid(scheduleGroups.size <= MAX_SCHEDULE_GROUP_COUNT, "scheduleGroups")
        requireValid(isDistinct(scheduleGroups.map { it.id }), "scheduleGroups")
        requireValid(trackGroups.size <= MAX_TRACK_GROUP_COUNT, "trackGroups")
        requireValid(isDistinct(trackGroups.map { it.name.lowercase() }), "trackGroups.name")
        val tracks = trackGroups.flatMap { it.tracks }
        requireValid(isDistinct(trackGroups.map { it.id } + tracks.map { it.id }), "trackGroups")
        // 일정은 한 표에 있어 그룹이 달라도 id가 겹칠 수 없다. 선택지도 같다
        val allSchedules = allSchedules()
        requireValid(isDistinct(allSchedules.map { it.id }), "schedules")
        requireValid(isDistinct(allSchedules.flatMap { schedule -> schedule.statusOptions.map { it.id } }), "schedules")
        requireValidTargets()
        requireValidStages()
    }

    // 기본 일정: 항목을 붙이지 않은 그룹의 일정(그룹 순서대로)
    val schedules: List<Schedule> get() = scheduleGroups.filter { it.target.everyone }.flatMap { it.schedules }

    // 그 항목 하나만 붙인 그룹의 일정(옛 모양 응답의 overrides.schedules)
    fun schedulesOf(track: TrackId): List<Schedule> =
        scheduleGroups.filter { it.target.trackIds == listOf(track) }.flatMap { it.schedules }

    // 모든 그룹의 일정(그룹 순서)
    fun allSchedules(): List<Schedule> = scheduleGroups.flatMap { it.schedules }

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
    // 순서: 칸(TrackField 순서). 일정은 더하기만 하므로 충돌이 없다
    fun trackConflicts(): List<TrackConflict> = TrackField.entries.mapNotNull { field ->
        val overriding = trackGroups.map { group -> group.tracks.filter { it.overrides.overrides(field) } }
            .filter { it.isNotEmpty() }
        if (overriding.size < 2) null else TrackConflict(field, overriding.flatten().map { it.id })
    }

    // 일정이 갈리는 구분: 지원할 때 고르는 구분 가운데 일정그룹에 붙인 항목이나 활동 기간을 덮어쓰는 항목이 하나라도 있는 묶음.
    // 이 구분을 모두 골라야 선발 과정과 활동 일정의 날짜를 보여 준다(docs/api/participation.md "활동의 타임라인", 계약 "트랙을 골라야
    // 일정이 보입니다"). 일정을 적지 않은 구분은 묻지 않는다. 호스트가 배정하는 구분도 묻지 않는다: 지원자가 고를 수 없고, 배정받기 전에는
    // 공통 일정만 보인다(계약 "아직 배정받지 않은 참가자는 공통 항목만"). selectionOnly면 선발 일정이 든 그룹에 붙인 구분만이다
    fun choiceGroups(selectionOnly: Boolean = false): List<TrackGroup> {
        val targeted = scheduleGroups
            .filter { group -> !selectionOnly || group.schedules.any { it.phase == SchedulePhase.SELECTION } }
            .flatMap { it.target.trackIds }
            .toSet()
        return trackGroups.filter { group ->
            group.mode == TrackMode.APPLY &&
                group.tracks.any { it.id in targeted || (!selectionOnly && it.overrides.period != null) }
        }
    }

    // 고른 구분 항목으로 해석한 값(docs/api/activity.md "해석 규칙": 타임라인, 내 활동, 캘린더 피드, 알림이 모두 이것을 쓴다).
    // trackIds 가운데 이 활동에 없는 id는 고르지 않은 것으로 보고, 한 묶음의 항목이 둘 이상이면 그 묶음의 항목 순서로 처음 것만 고른 것으로 본다.
    // 칸마다 그 칸을 덮어쓴 마지막(뒤 묶음) 항목의 값을 통째로 쓰고 없으면 기본값을 쓴다. 일정은 더하기다: 고른 항목에 맞는 모든
    // 일정그룹(항목을 붙이지 않은 그룹 포함)의 일정을 그룹 순서대로 잇는다. 선발 단계를 적은 활동은 선발 일정을 단계 순서(진행, 발표)로 세워 앞에 둔다
    fun resolve(trackIds: Collection<TrackId>): ResolvedActivity {
        val ids = trackIds.toSet()
        val chosen = trackGroups.mapNotNull { group -> group.tracks.firstOrNull { it.id in ids } }
        val overrides = chosen.map { it.overrides }
        val chosenIds = chosen.map { it.id }.toSet()
        val groupOf = groupOfTrack()
        val schedules = inStageOrder(
            scheduleGroups.filter { it.target.matches(chosenIds, groupOf) }.flatMap { it.schedules },
        )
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
            schedules = schedules,
            stages = stagesOf(schedules),
        )
    }

    // 값을 모두 바꾼 활동(전체 바꾸기). 만들 때와 같은 규칙으로 정리한다. 다른 프로그램으로 옮기는 것도 된다.
    // scheduleGroups에서 이 활동의 일정과 id가 같은 것은 그 일정을 고친 것이고, 나머지는 새 일정이며, 빠진 일정은 지워진다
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
        scheduleGroups: List<ScheduleGroup>,
        trackGroups: List<TrackGroup>,
        stages: List<StageDefinition>,
        joining: Joining,
        description: String? = null,
        descriptionSourceUrl: String? = null,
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
        scheduleGroups,
        trackGroups,
        stages,
        joining,
        description,
        descriptionSourceUrl,
    ).copy(closedAt = closedAt, onlineLinksPublic = onlineLinksPublic, collectionSource = collectionSource)

    // 소개만 바꾼 활동(PUT /v1/activities/{id}/description). 비우면 소개와 출처를 모두 지운다
    fun describe(description: String?, descriptionSourceUrl: String?): Activity = copy(
        description = description?.let(::cleanedDescription),
        descriptionSourceUrl = descriptionSourceUrl?.trim()?.ifEmpty { null },
    )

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
        const val MAX_SCHEDULE_COUNT = 50 // 한 일정그룹의 일정 수
        const val MAX_SCHEDULE_GROUP_COUNT = 200
        const val MAX_STAGE_COUNT = 5 // 계약 "선발 단계": 최대 5단계
        const val MAX_TRACK_GROUP_COUNT = 5
        const val DESCRIPTION_MAX_LENGTH = 2000 // activities.description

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
            scheduleGroups: List<ScheduleGroup>,
            trackGroups: List<TrackGroup>,
            stages: List<StageDefinition> = emptyList(),
            joining: Joining = Joining.EXTERNAL,
            description: String? = null,
            descriptionSourceUrl: String? = null,
            onlineLinksPublic: Boolean = false,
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
            scheduleGroups = scheduleGroups,
            trackGroups = trackGroups,
            stages = stages,
            joining = joining,
            description = description?.let(::cleanedDescription),
            descriptionSourceUrl = descriptionSourceUrl?.trim()?.ifEmpty { null },
            onlineLinksPublic = onlineLinksPublic,
        )

        // 소개 글의 정리: 줄바꿈을 \n으로 맞추고 한글을 조합형으로, 앞뒤 공백을 지운다. 비면 없는 것(null)이다
        private fun cleanedDescription(text: String): String? =
            cleaned(text.replace("\r\n", "\n").replace('\r', '\n')).ifEmpty { null }

        // 소개 글: 비지 않고 DESCRIPTION_MAX_LENGTH자까지, 줄바꿈 · 탭 밖의 제어 문자가 없다
        private fun isDescription(text: String) = text.isNotEmpty() &&
            text == text.trim() &&
            text.length <= DESCRIPTION_MAX_LENGTH &&
            text.none { it.isISOControl() && it != '\n' && it != '\t' }

        internal fun isUrl(url: String) = url.length <= URL_MAX_LENGTH && URL.matches(url)

        // 자격 줄 목록(필수·우대 같은 규칙): MAX_ELIGIBILITY_COUNT줄까지, 줄마다 ELIGIBILITY_MAX_LENGTH자까지의 한 줄
        private fun isEligibility(lines: List<String>) =
            lines.size <= MAX_ELIGIBILITY_COUNT && lines.all { isOneLine(it, ELIGIBILITY_MAX_LENGTH) }
    }
}
