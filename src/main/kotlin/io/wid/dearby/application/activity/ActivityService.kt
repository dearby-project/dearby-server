package io.wid.dearby.application.activity

import io.wid.dearby.application.activity.required.ActivityRepository
import io.wid.dearby.application.activity.required.RecordedOptions
import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.place.PlaceLocator
import io.wid.dearby.application.program.ProgramHostType
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.application.program.ProgramView
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.CollectionSource
import io.wid.dearby.domain.activity.JoinMode
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.ScheduleGroup
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.StageDefinition
import io.wid.dearby.domain.activity.StageRef
import io.wid.dearby.domain.activity.StatusOption
import io.wid.dearby.domain.activity.Track
import io.wid.dearby.domain.activity.TrackGroup
import io.wid.dearby.domain.activity.TrackGroupLabel
import io.wid.dearby.domain.activity.TrackGroupSetting
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.activity.TrackMode
import io.wid.dearby.domain.activity.TrackOverrides
import io.wid.dearby.domain.activity.TrackTarget
import io.wid.dearby.domain.activity.cleaned
import io.wid.dearby.domain.activity.splitSchedule
import io.wid.dearby.domain.activity.withTrackSettings
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.collection.CollectedActivity
import io.wid.dearby.domain.collection.CollectedField
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID

// 활동(docs/api/activity.md, #95): 조회(한 건·프로그램별 목록·공개 목록 #97)와 관리자의 만들기·고치기·지우기. program을 한 방향으로
// 부르고(응답에 붙이는 프로그램 요약, 프로그램 확인) program은 activity를 모른다. 바꾸는 규칙은 Activity·Schedule에 있고 여기서는
// 불러오기·잠금, 본문의 id가 가리키는 일정·구분 찾기, 메서드 부르기, 저장과 트랜잭션만 한다(#35).
// 없는 프로그램과 같은 이름은 DB 제약이 막는다(저장소가 400·409로 바꾼다).
// 조회는 활동, 일정, 상태 선택지, 프로그램·조직·태그·개수를 차례로 읽으므로 한 시점의 DB를 보게 한다(REPEATABLE_READ, ProgramService와 같다).
// 격리 수준은 트랜잭션을 여는 쪽이 정하므로, 다른 서비스가 자기 트랜잭션 안에서 이 조회를 부를 때는 그쪽이 REPEATABLE_READ로 열어야 한다
@Service
@Suppress("TooManyFunctions") // 부르는 쪽의 용도마다 함수 하나다(조회 · 잠금 · 쓰기)
class ActivityService(
    private val activityRepository: ActivityRepository,
    private val programService: ProgramService,
    private val recordedOptions: RecordedOptions,
    private val authorityService: AuthorityService,
    private val placeLocator: PlaceLocator,
) {

    /**
     * id로 찾은 활동과 그 프로그램, 지금의 모집 상태.
     * @throws NotFoundException 없는 활동일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(id: ActivityId, viewer: User? = null): ActivityView {
        val activityView = view(activityRepository.findByIds(listOf(id)).singleOrNull() ?: throw notFound(id))
        // 숨긴 프로그램 · 연 사람이 탈퇴한 프로그램의 활동은 없는 것처럼(#117). 링크 공개(LINK_ONLY)는 열리고,
        // 운영자와 그 프로그램을 운영하는 사람에게는 늘 열린다(ProgramService.opensTo)
        if (!programService.opensTo(activityView.program, viewer)) throw notFound(id)
        return activityView
    }

    // ids 가운데 있는 활동을 응답 모양(프로그램·모집 상태)으로 id로 찾게 둔다. 내 활동 목록(#104)이 담은 활동을 한 번에 읽는다.
    // now는 내 활동의 상태를 정한 시각과 같게 부르는 쪽이 넘긴다(서울 시각, 분까지). 없는 id는 빠진다
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun find(ids: Collection<ActivityId>, now: LocalDateTime): Map<ActivityId, ActivityView> {
        val activities = activityRepository.findByIds(ids.distinct())
        val programs = programService.find(activities.map { it.programId }, now)
        return activities.associate {
            it.id to ActivityView(it, programs.getValue(it.programId), it.recruitmentStatus(now))
        }
    }

    // ids 가운데 viewer에게 열리는 활동(get과 같은 판정: 숨긴 프로그램 · 연 사람이 탈퇴한 프로그램의 활동은 뺀다)을 id로 찾게 둔다.
    // 명함(docs/api/card-exchange.md)이 만난 활동과 건넨 사람의 활동 기록을 받은 사람에게 보일 때 쓴다
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun findOpenTo(ids: Collection<ActivityId>, viewer: User?): Map<ActivityId, ActivityView> {
        if (ids.isEmpty()) return emptyMap()
        val now = seoulNow()
        val activities = activityRepository.findByIds(ids.distinct())
        val programs = programService.find(activities.map { it.programId }, now)
        return activities
            .map { ActivityView(it, programs.getValue(it.programId), it.recruitmentStatus(now)) }
            .filter { programService.opensTo(it.program, viewer) }
            .associateBy { it.activity.id }
    }

    /**
     * 사용자 기록(내 활동, #104)을 쓰기 전에 부른다: 활동 행을 잠그고(key share) 읽는다. 부른 쪽의 트랜잭션이 끝날 때까지 이 활동의
     * 고치기·지우기가 기다리므로 읽은 일정·선택지·항목으로 검증하고 저장해도 그 사이에 지워지지 않는다. 사용자끼리는 서로 막지 않는다.
     * 관리자 고치기와 같은 순서(활동 행 먼저)로 잡아 서로 맞물리지 않게 한다.
     * @throws NotFoundException 없는 활동일 때
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun lockForRecord(id: ActivityId): Activity = activityRepository.findForKeyShare(id) ?: throw notFound(id)

    /**
     * 앱 참여 신청 · 승인 · 거절(#117) 전에 부른다: 활동 행을 잠그고(for no key update) 읽는다. 신청 · 결정끼리 차례가 정해져 정원 셈이
     * 어긋나지 않는다. 부른 쪽이 처음부터 이 잠금으로 잡는다(key share로 잡은 뒤 올리면 교착이 날 수 있다).
     * 그 활동의 프로그램이 viewer에게 열리지 않으면(숨김 · 연 사람 탈퇴) 없는 활동처럼 404다.
     * @throws NotFoundException 없는 활동이거나 열리지 않을 때
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun lockForApplication(id: ActivityId, viewer: User): Activity {
        val activity = lockForJoining(id)
        val program = programService.find(listOf(activity.programId), seoulNow()).getValue(activity.programId)
        if (!programService.opensTo(program, viewer)) throw notFound(id)
        return activity
    }

    /**
     * 앱 참여 활동의 참가 기록 쓰기(결정, 앱 참여 활동의 담기) 전에 부른다: 활동 행을 lockForApplication과 같은 잠금(for no key update)으로
     * 잡고 읽는다. 열림 판정은 하지 않는다(숨긴 프로그램에서도 운영하는 사람의 결정과 본인 기록은 된다).
     * @throws NotFoundException 없는 활동일 때
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun lockForJoining(id: ActivityId): Activity = activityRepository.findForNoKeyUpdate(id) ?: throw notFound(id)

    // 잠그지 않고 읽은 참여 방식(어느 잠금으로 잡을지 고르려고). 없는 활동이면 null
    @Transactional(readOnly = true)
    fun joinModeOf(id: ActivityId): JoinMode? = activityRepository.findByIds(listOf(id)).singleOrNull()?.joining?.mode

    // 그 일정(기본 일정이나 항목 일정)이 딸린 활동의 id. 없는 일정이면 null
    @Transactional(readOnly = true)
    fun findIdBySchedule(scheduleId: ScheduleId): ActivityId? = activityRepository.findIdBySchedule(scheduleId)

    /**
     * 공개 목록(#97, docs/api/activity.md "공개 목록"): 모집 상태가 status인 활동(null이면 OPEN → UPCOMING → CLOSED를 이어서)의
     * 한 쪽과 전체 수. programId가 있으면 그 프로그램의 것만. CLOSED는 지난 3년 안의 것만.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     * @throws NotFoundException programId가 없는 프로그램일 때
     */
    @Throws(InvalidInputException::class, NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun browse(
        status: RecruitmentStatus?,
        programId: ProgramId?,
        page: Int,
        size: Int,
        viewer: User? = null,
        filter: ActivityBrowseFilter = ActivityBrowseFilter.PUBLIC,
    ): ActivitySummaryPage {
        val offset = offsetOf(page, size)
        val now = seoulNow()
        // 프로그램 화면(programId)은 그 프로그램이 viewer에게 열려야 한다. 열리면 그 활동을 공개 규칙 없이 준다
        programId?.let { requireOpens(it, viewer, now) }
        val summaries = activityRepository.findSummaries(status, programId, now, offset, size, filter)
        val programs = programService.find(summaries.map { it.programId }, now)
        return ActivitySummaryPage(
            summaries.map {
                ActivitySummaryView(it, programs.getValue(it.programId), it.recruitmentStatus(now))
            },
            activityRepository.countSummaries(status, programId, now, filter),
        )
    }

    /**
     * 발견 목록(docs/api/discover.md "발견 목록")의 한 쪽: 공개 프로그램마다 대표 회차 한 줄. 모집 중인 줄(마감이 가까운 순)에 이어
     * 모집 예정인 줄(시작이 가까운 순), 이어서 지난 시리즈의 줄(가장 최근 기수가 최근인 순, 2026-11-24)이다. status는 OPEN · UPCOMING ·
     * CLOSED로 한 묶음만 고른다. tagId는 분야(태그)다.
     * cursor는 앞 쪽이 준 nextCursor이고 없으면 처음부터다. location은 위치 거르기 · 거리 순(지역 색인)이다.
     * @throws InvalidInputException size가 1~100 밖일 때, 읽을 수 없는 cursor(거리 순과 아닌 것의 커서를 섞은 것 포함)
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun discover(
        status: RecruitmentStatus?,
        tagId: UUID?,
        size: Int,
        cursor: String?,
        location: ActivityLocationFilter = ActivityLocationFilter.NONE,
    ): DiscoverPage {
        if (size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        val after = cursor?.let {
            DiscoverPosition.decode(it)?.takeIf { position ->
                (position.distanceMeters != null) == location.sortByDistance
            } ?: throw InvalidInputException("요청 값이 올바르지 않습니다: cursor")
        }
        val now = seoulNow()
        // 하나 더 읽어 다음 쪽이 있는지 안다
        val rows = activityRepository.findDiscoverRows(status, tagId, now, after, size + 1, location)
        val shown = rows.take(size)
        val programs = programService.find(shown.map { it.activity.programId }, now)
        return DiscoverPage(
            shown.map {
                ActivitySummaryView(
                    it.activity,
                    programs.getValue(it.activity.programId),
                    it.activity.recruitmentStatus(now),
                )
            },
            shown.lastOrNull()?.position?.encode()?.takeIf { rows.size > size },
            activityRepository.countDiscoverRows(status, tagId, now, location),
        )
    }

    /**
     * 지역 목록의 활동 수(지역 색인, docs/api/region-field.md): 공개 목록(GET /v1/activities)에 나오는 활동을 위치의 시 · 도,
     * 시 · 도 + 시 · 군 · 구, 온라인으로 센 수. 같은 조건의 목록(region=…)의 totalCount와 같다
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun regionCounts(): RegionActivityCounts = activityRepository.countByRegion(seoulNow())

    /**
     * 공개 이름 검색(docs/api/discover.md "검색")의 조건: 공개 목록에 활동 이름만 더한다. q는 운영자용 조건과 같게 정리한다.
     * @throws InvalidInputException q가 100자를 넘을 때
     */
    @Throws(InvalidInputException::class)
    fun searchFilter(query: String): ActivityBrowseFilter = adminFilter(
        includeHiddenPrograms = false,
        includeLinkOnlyPrograms = false,
        programHost = null,
        includeClosed = false,
        query = query,
    )

    /**
     * 지난 활동 추가의 검색(docs/api/discover.md "검색"의 includeEnded): 공개 목록에서 지난 3년 한도를 풀고(오래전에 끝난 활동 · 지난 기수까지),
     * q가 있으면 활동 이름이나 프로그램(시리즈) 이름으로 찾는다.
     * @throws InvalidInputException q가 100자를 넘을 때
     */
    @Throws(InvalidInputException::class)
    fun endedSearchFilter(query: String?): ActivityBrowseFilter = adminFilter(
        includeHiddenPrograms = false,
        includeLinkOnlyPrograms = false,
        programHost = null,
        includeClosed = true,
        query = query,
    ).copy(queryProgramName = true)

    /**
     * 운영자용 활동 목록 조건(#182)을 정리한다. q는 NFC로 맞추고 앞뒤 공백을 지우며 비면 검색하지 않는다. 프로그램 쪽 조건은 프로그램 목록과 같다.
     * @throws InvalidInputException q가 100자를 넘을 때
     */
    @Throws(InvalidInputException::class)
    fun adminFilter(
        includeHiddenPrograms: Boolean,
        includeLinkOnlyPrograms: Boolean,
        programHost: ProgramHostType?,
        includeClosed: Boolean,
        query: String?,
    ): ActivityBrowseFilter {
        val normalized = programService.adminFilter(includeHiddenPrograms, includeLinkOnlyPrograms, programHost, query)
        return ActivityBrowseFilter(normalized.copy(query = null), normalized.query, includeClosed)
    }

    /**
     * 그 프로그램에 딸린 활동을 최근에 만든 순으로 한 쪽(page는 0부터)과 전체 수.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     * @throws NotFoundException 없는 프로그램일 때
     */
    @Throws(InvalidInputException::class, NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun listByProgram(programId: ProgramId, page: Int, size: Int, viewer: User? = null): ActivityPage {
        val offset = offsetOf(page, size)
        val now = seoulNow()
        val program = requireOpens(programId, viewer, now)
        return ActivityPage(
            activityRepository.findPage(programId, offset, size).map {
                ActivityView(it, program, it.recruitmentStatus(now))
            },
            activityRepository.count(programId),
        )
    }

    /**
     * 활동을 만든다. 활동·일정·상태 선택지·구분 묶음·항목의 id와 만든 시각은 서버가 정한다. 운영자가 아니면 그 프로그램에서
     * activity.create가 있어야 하고, 만든 사람은 이 활동의 개설자 역할을 받는다(#136).
     * @throws ForbiddenException activity.create가 없을 때
     * @throws InvalidInputException 값이 규칙에 맞지 않을 때, 일정·선택지·묶음·항목에 id를 보냈을 때, 항목 일정의 replaces가
     *   기본 일정 밖일 때, 프로그램이 없을 때
     * @throws ConflictException 그 프로그램에 같은 이름의 활동이 있을 때(ACTIVITY_NAME_TAKEN)
     */
    @Throws(ForbiddenException::class, InvalidInputException::class, ConflictException::class)
    @Transactional
    fun create(user: User, draft: ActivityDraft): ActivityView {
        authorityService.requireToCreateIn(user, Permission.ACTIVITY_CREATE, Scope.program(draft.programId))
        val activityDraft = located(draft)
        val built = built(activityDraft, null)
        val activity = with(activityDraft) {
            Activity.create(
                id = UUID.randomUUID(),
                programId = programId,
                name = name,
                recruitment = recruitment,
                period = period(programId, period, built.baseSchedules, MomentRange.UNKNOWN),
                place = place,
                applyUrl = applyUrl,
                officialUrl = officialUrl,
                eligibility = eligibility,
                preferredEligibility = preferredEligibility,
                fee = fee,
                benefits = benefits,
                scheduleGroups = built.scheduleGroups,
                trackGroups = built.trackGroups,
                stages = built.stages,
                joining = joining,
                description = description,
                descriptionSourceUrl = descriptionSourceUrl,
                onlineLinksPublic = onlineLinksPublic,
            )
        }
        activityRepository.create(activity, now())
        authorityService.grantFounderIfMember(user, Scope.activity(activity.id))
        return view(activity)
    }

    /**
     * 활동의 값을 모두 바꾼다. 활동 행을 잠그고 읽으므로 동시에 고쳐도 차례로 저장된다. 본문의 일정·선택지 가운데 id가 있는 것은
     * 그 행을 고치고(id가 그대로 남는다) 없는 것은 새로 만들며, 본문에 없는 일정·선택지는 지운다.
     * 구분 묶음·항목·항목 일정도 같다(id는 원래 있던 부모 안에서만 찾는다). 운영자가 아니면 activity.edit이 있어야 하고
     * 다른 프로그램으로 옮길 수 없다(#136).
     * @throws NotFoundException 없는 활동일 때
     * @throws ForbiddenException activity.edit이 없을 때, 운영자가 아닌데 프로그램을 바꿀 때
     * @throws InvalidInputException 값이 규칙에 맞지 않을 때, 이 활동에 없는 일정·선택지·묶음·항목 id를 보냈을 때, 프로그램이 없을 때
     * @throws ConflictException 그 프로그램에 같은 이름의 다른 활동이 있을 때(ACTIVITY_NAME_TAKEN), 사용자 단계 기록이 고른 일정을
     *   지울 때(SCHEDULE_IN_USE), 고른 선택지를 지우거나 종류를 바꿀 때(STATUS_OPTION_IN_USE, Activity.requireKeepsRecorded)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, InvalidInputException::class, ConflictException::class)
    @Transactional
    fun update(user: User, id: ActivityId, draft: ActivityDraft): ActivityView {
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(id))
        val activityDraft = located(draft)
        val current = activityRepository.findForUpdate(id) ?: throw notFound(id)
        if (activityDraft.programId != current.programId) authorityService.requireAdminToMove(user)
        // 지원함 기록(본인 기록이나 앱 참여 신청)이 있는 활동은 참여 방식을 바꾸지 않는다(#117): 바깥 지원 기록과 앱 신청이 섞이지 않게
        if (activityDraft.joining.mode != current.joining.mode && recordedOptions.hasApplied(id)) {
            throw ConflictException(
                "지원한 사람이 있는 활동은 참여 방식을 바꿀 수 없습니다",
                "Join mode change with applications: $id",
                "HAS_APPLICATIONS",
            )
        }
        val built = built(activityDraft, current)
        val activity = with(activityDraft) {
            current.edit(
                programId = programId,
                name = name,
                recruitment = recruitment,
                period = period(programId, period, built.baseSchedules, current.period),
                place = place,
                applyUrl = applyUrl,
                officialUrl = officialUrl,
                eligibility = eligibility,
                preferredEligibility = preferredEligibility,
                fee = fee,
                benefits = benefits,
                scheduleGroups = built.scheduleGroups,
                trackGroups = built.trackGroups,
                stages = built.stages,
                joining = joining,
                description = description,
                descriptionSourceUrl = descriptionSourceUrl,
            )
        }
        // 활동 행을 잠근 뒤라 사용자 기록 쓰기(활동 행을 key share로 먼저 잡는다)가 그 사이에 끼지 않는다
        current.requireKeepsRecorded(activity, recordedOptions.find(current.allSchedules().map { it.id }))
        // 지원자에게 결과를 정한(표시 · 발표) 선발 단계는 지울 수 없다(계약 "지원자가 아직 도달하지 않은 단계만 추가 · 삭제")
        val kept = activity.stages.map { it.id }.toSet()
        recordedOptions.stagesWithResults(id).firstOrNull { it !in kept }?.let {
            throw ConflictException(
                "결과를 정한 지원자가 있는 선발 단계는 지울 수 없습니다: $it",
                "Stage in use: $it",
                "STAGE_IN_USE",
            )
        }
        activityRepository.update(activity, now())
        // 다시 읽는다: 쉬는 날 · 회차 예외(따로 저장)가 붙은 일정으로 응답한다
        return view(activityRepository.findByIds(listOf(id)).singleOrNull() ?: activity)
    }

    /**
     * 반복 일정 하나를 date에서 둘로 나눈다("이 일정부터", docs/api/activity.md "쉬는 날과 회차 예외"): 앞은 그 일정(date 앞까지), 뒤는 같은 그룹의
     * 다음 자리에 새 일정이다. 운영자이거나 activity.edit이 있어야 한다. 회차 예외를 옮기는 일은 부르는 쪽이 같은 트랜잭션에서 한다.
     * @return 나눈 일정이 딸린 활동의 id와 새 일정의 id
     * @throws NotFoundException 없는 일정일 때
     * @throws ForbiddenException activity.edit이 없을 때
     * @throws InvalidInputException 그 일정의 회차가 아닐 때(date), 반복 일정이 아닐 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class, InvalidInputException::class)
    @Transactional
    fun splitSchedule(user: User, scheduleId: ScheduleId, date: java.time.LocalDate): Pair<ActivityId, ScheduleId> {
        val id = findIdBySchedule(scheduleId) ?: throw scheduleNotFound(scheduleId)
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(id))
        val current = activityRepository.findForUpdate(id) ?: throw notFound(id)
        val newId = UUID.randomUUID()
        activityRepository.update(current.splitSchedule(scheduleId, date, newId), now())
        return id to newId
    }

    private fun scheduleNotFound(scheduleId: ScheduleId) =
        NotFoundException("일정을 찾을 수 없습니다", "Schedule not found: $scheduleId", "SCHEDULE_NOT_FOUND")

    /**
     * 수집한 값을 이미 있는 활동에 반영한다(docs/api/collection.md "반영"). fields의 칸만 바꾸고 나머지(구분 · 선발 단계 · 참여 방식 등)는 그대로다.
     * 일정은 CollectedScheduleMerge가 기본 일정에 합친다. dropSchedules(수집한 블록이 대신하는 옛 조각 일정, blockReplacements)는 기본 일정에서 뺀다.
     * 고치기와 같은 잠금 · 기록 지키기 규칙을 따른다.
     * @throws NotFoundException 없는 활동일 때
     * @throws ForbiddenException activity.edit이 없을 때
     * @throws InvalidInputException 합친 값이 활동 규칙에 맞지 않을 때
     * @throws ConflictException 같은 이름의 다른 활동이 있을 때, 고른 일정 · 선택지를 지울 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class, InvalidInputException::class, ConflictException::class)
    @Transactional
    fun applyCollected(
        user: User,
        id: ActivityId,
        values: CollectedValues,
        fields: Set<CollectedField>,
        replaceSchedules: Boolean,
        dropSchedules: Set<ScheduleId> = emptySet(),
    ): ActivityView {
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(id))
        // 장소 정규화는 바깥 API를 부를 수 있어 활동 행 잠금 앞에서 한다
        val place = if (CollectedField.PLACE in fields) placeLocator.locate(values.place) else null
        val current = activityRepository.findForUpdate(id) ?: throw notFound(id)
        fun <T> pick(field: CollectedField, value: T, keep: T) = if (field in fields) value else keep
        val activity = current.edit(
            programId = current.programId,
            name = pick(CollectedField.NAME, values.name, current.name),
            recruitment = pick(CollectedField.RECRUITMENT, values.recruitment, current.recruitment),
            period = pick(CollectedField.PERIOD, values.period, current.period),
            place = pick(CollectedField.PLACE, place, current.place),
            applyUrl = pick(CollectedField.APPLY_URL, values.applyUrl, current.applyUrl),
            officialUrl = pick(CollectedField.OFFICIAL_URL, values.officialUrl, current.officialUrl),
            eligibility = pick(CollectedField.ELIGIBILITY, values.eligibility, current.eligibility),
            preferredEligibility = pick(
                CollectedField.PREFERRED_ELIGIBILITY,
                values.preferredEligibility,
                current.preferredEligibility,
            ),
            fee = pick(CollectedField.FEE, values.fee, current.fee),
            benefits = pick(CollectedField.BENEFITS, values.benefits, current.benefits),
            scheduleGroups = if (CollectedField.SCHEDULES in fields) {
                CollectedScheduleMerge.merge(current, values.schedules, replaceSchedules, dropSchedules)
            } else {
                current.scheduleGroups
            },
            trackGroups = current.trackGroups,
            stages = current.stages,
            joining = current.joining,
            description = pick(CollectedField.DESCRIPTION, values.description, current.description),
            descriptionSourceUrl = pick(
                CollectedField.DESCRIPTION,
                values.descriptionSourceUrl,
                current.descriptionSourceUrl,
            ),
        )
        current.requireKeepsRecorded(activity, recordedOptions.find(current.allSchedules().map { it.id }))
        activityRepository.update(activity, now())
        return view(activityRepository.findByIds(listOf(id)).singleOrNull() ?: activity)
    }

    /**
     * 자동 수집의 출처(활동의 출처 링크 · 수집 시각)와 수집한 일정의 원문 링크를 적는다(docs/api/collection.md "활동에 싣는 수집 정보").
     * 수집 반영(CollectionApplier) · 같다고 확인한 결과가 부른다. 권한은 부르는 쪽이 이미 봤다. 일정은 merge와 같은 짝짓기로 찾고,
     * 원문 링크가 없는 수집 일정은 그 일정의 링크를 지우지 않는다. source가 null이면(칸에 넣을 수 없는 출처) 활동의 출처는 그대로 둔다.
     * 없는 활동이면 아무것도 하지 않는다
     */
    @Transactional
    fun recordCollectionSource(id: ActivityId, source: CollectionSource?, schedules: List<CollectedScheduleValue>) {
        val current = activityRepository.findForUpdate(id) ?: return
        activityRepository.saveCollectionSource(id, source, CollectedScheduleMerge.sourceLinks(current, schedules))
    }

    /**
     * 활동을 지운다. 일정과 상태 선택지, 구분도 함께 지워진다. 운영자나 개설자(이 활동이나 위쪽 범위의 개설자 역할)만 지운다(#136).
     * @throws NotFoundException 없는 활동일 때
     * @throws ForbiddenException 운영자도 개설자도 아닐 때
     * @throws ConflictException 그 활동의 참가 기록이 있을 때(HAS_PARTICIPATIONS, #104)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class)
    @Transactional
    fun delete(user: User, id: ActivityId) {
        authorityService.requireFounder(user, Scope.activity(id))
        if (!activityRepository.delete(id)) throw notFound(id)
    }

    /**
     * 모집을 닫거나(closed) 다시 연다(#117). 닫으면 모집 기간과 관계없이 모집 상태가 CLOSED다. 운영자이거나 activity.edit이 있어야 한다.
     * 이미 닫힌 활동을 닫거나 열린 활동을 열면 그대로다.
     * @throws NotFoundException 없는 활동일 때
     * @throws ForbiddenException activity.edit이 없을 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    @Transactional
    fun setClosed(user: User, id: ActivityId, closed: Boolean): ActivityView {
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(id))
        val current = activityRepository.findForUpdate(id) ?: throw notFound(id)
        val activity = if (closed) current.close(now()) else current.reopen()
        if (activity != current) activityRepository.update(activity, now())
        return view(activity)
    }

    /**
     * 접속 링크를 모두에게 공개하거나(public) 확정된 참가자에게만 보이게 한다(docs/api/activity.md "접속 링크 공개", 계약 "장소와 온라인").
     * 운영자이거나 activity.edit이 있어야 한다. 이미 그 값이면 그대로다.
     * @throws NotFoundException 없는 활동일 때
     * @throws ForbiddenException activity.edit이 없을 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    @Transactional
    fun setOnlineLinksPublic(user: User, id: ActivityId, public: Boolean): ActivityView {
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(id))
        val current = activityRepository.findForUpdate(id) ?: throw notFound(id)
        val activity = current.copy(onlineLinksPublic = public)
        if (activity != current) activityRepository.update(activity, now())
        return view(activityRepository.findByIds(listOf(id)).singleOrNull() ?: activity)
    }

    /**
     * 소개 글만 바꾼다(PUT /v1/activities/{id}/description, docs/api/activity.md "소개"). 운영자이거나 activity.edit이 있어야 한다.
     * 비우면 소개와 출처를 지운다.
     * @throws NotFoundException 없는 활동일 때
     * @throws ForbiddenException activity.edit이 없을 때
     * @throws InvalidInputException 소개가 2000자를 넘거나 출처가 https 주소가 아닐 때, 소개 없이 출처만 줄 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class, InvalidInputException::class)
    @Transactional
    fun describe(user: User, id: ActivityId, description: String?, descriptionSourceUrl: String?): ActivityView {
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(id))
        val current = activityRepository.findForUpdate(id) ?: throw notFound(id)
        val activity = current.describe(description, descriptionSourceUrl)
        if (activity != current) activityRepository.update(activity, now())
        return view(activity)
    }

    /**
     * 트랙 설정을 통째로 바꾼다(docs/api/activity.md "트랙 설정"): 묶음마다 가리기와 항목마다의 정원.
     * 빠진 묶음은 가리기를 끄고 빠진 항목은 정원을 비운다. 운영자이거나 activity.edit이 있어야 한다. 이미 정원보다 많이 확정됐어도 막지 않는다
     * (활동 정원과 같다: 그 뒤의 확정이 409다).
     * @throws NotFoundException 없는 활동일 때
     * @throws ForbiddenException activity.edit이 없을 때
     * @throws InvalidInputException 이 활동에 없는 묶음 · 항목, 골라 담기 묶음의 가리기, "지원할 때 고름"이 아닌 묶음의 정원, 범위 밖 정원
     */
    @Throws(NotFoundException::class, ForbiddenException::class, InvalidInputException::class)
    @Transactional
    fun setTrackSettings(user: User, id: ActivityId, settings: List<TrackGroupSetting>): ActivityView {
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(id))
        val current = activityRepository.findForUpdate(id) ?: throw notFound(id)
        val activity = current.withTrackSettings(settings)
        if (activity != current) activityRepository.update(activity, now())
        return view(activityRepository.findByIds(listOf(id)).singleOrNull() ?: activity)
    }

    // 그 프로그램이 viewer에게 열리면 그 프로그램, 아니면(없는 프로그램 포함) 404
    private fun requireOpens(programId: ProgramId, viewer: User?, now: LocalDateTime): ProgramView =
        programService.find(listOf(programId), now)[programId]?.takeIf { programService.opensTo(it, viewer) }
            ?: throw NotFoundException("프로그램을 찾을 수 없습니다", "Program not found: $programId")

    // 활동 기간. 사용자가 연 프로그램(organizationId 없음, #117)의 활동은 보낸 기간 대신 활동 일정으로 계산하고(#118)
    // 조직 프로그램의 활동은 보낸 기간 그대로다. 계산할 일정이 없으면 저장된 기간(saved, 만들기는 없음)을 둔다:
    // #118 전에 손으로 넣은 기간을 고치기가 지우지 않게(2026-11-12 결정)
    private fun period(
        programId: ProgramId,
        sent: MomentRange,
        schedules: List<Schedule>,
        saved: MomentRange,
    ): MomentRange {
        val program = programService.find(listOf(programId), seoulNow())[programId]?.program
        if (program == null || program.organizationId != null) return sent
        return Schedule.periodOf(schedules).takeIf { it != MomentRange.UNKNOWN } ?: saved
    }

    // 본문에서 만든 구분 · 선발 단계 · 일정그룹. baseSchedules는 기본 일정(항목 없는 그룹의 일정)이다
    private class Built(
        val trackGroups: List<TrackGroup>,
        val stages: List<StageDefinition>,
        val scheduleGroups: List<ScheduleGroup>,
    ) {
        val baseSchedules: List<Schedule> get() = scheduleGroups.filter { it.target.everyone }.flatMap { it.schedules }
    }

    // 본문의 구분 · 선발 단계 · 일정을 도메인 값으로 바꾼다. id가 있으면 지금 활동(current)에서 찾고(없으면 400) 없으면 새 id를 준다
    private fun built(draft: ActivityDraft, current: Activity?): Built {
        val trackGroups = trackGroups(draft.trackGroups, current?.trackGroups.orEmpty())
        val knownStages = current?.stages.orEmpty().map { it.id }.toSet()
        val stages = draft.stages.mapIndexed { index, stage ->
            if (stage.id != null && stage.id !in knownStages) throw unknownId("selectionStages[$index].id")
            StageDefinition.create(stage.id ?: UUID.randomUUID(), stage.name)
        }
        return Built(trackGroups, stages, scheduleGroups(draft, current, trackGroups, stages))
    }

    // 본문의 일정을 일정그룹으로 옮긴다. schedules는 항목 없는 그룹(기본 일정), 항목의 overrides.schedules는 그 항목 하나를 붙인 그룹,
    // scheduleGroups는 항목을 둘 이상 붙인 그룹이다. 일정의 id는 이 활동의 어느 그룹에 있던 것이든 된다(다른 그룹으로 옮겨도 id와 단계 기록이 남는다).
    // 지금 있는 그룹과 그 순서를 지킨다(ScheduleGroupPlan): 옮긴 활동(V57)은 기본 일정이 여러 그룹에 나뉘어 있어 순서가 그룹에 달려 있다
    private fun scheduleGroups(
        draft: ActivityDraft,
        current: Activity?,
        trackGroups: List<TrackGroup>,
        stages: List<StageDefinition>,
    ): List<ScheduleGroup> {
        val known = current?.allSchedules().orEmpty().associateBy { it.id }
        val knownGroups = current?.scheduleGroups.orEmpty().map { it.id }.toSet()
        val explicit = draft.scheduleGroups.mapIndexed { index, group ->
            val path = "scheduleGroups[$index]"
            if (group.id != null && group.id !in knownGroups) throw unknownId("$path.id")
            if (group.trackIds.size < 2) throw unknownId("$path.trackIds")
            ScheduleGroup(
                id = group.id ?: UUID.randomUUID(),
                target = TrackTarget(group.trackIds),
                schedules = group.schedules.mapIndexed { scheduleIndex, schedule ->
                    schedule(schedule, known, stages, "$path.schedules[$scheduleIndex]")
                },
            )
        }
        val plan = ScheduleGroupPlan(current?.scheduleGroups.orEmpty(), explicit, UUID::randomUUID)
        plan.place(
            emptyList(),
            draft.schedules.mapIndexed { index, schedule -> schedule(schedule, known, stages, "schedules[$index]") },
        )
        draft.trackGroups.forEachIndexed { groupIndex, group ->
            group.tracks.forEachIndexed { trackIndex, track ->
                val path = "trackGroups[$groupIndex].tracks[$trackIndex].overrides.schedules"
                val schedules = track.overrides.schedules.mapIndexed { index, item ->
                    // 대신하는 일정은 이제 없다(일정은 더하기만 한다)
                    if (item.replaces != null) throw unknownId("$path[$index].replaces")
                    schedule(item.schedule, known, stages, "$path[$index]")
                }
                plan.place(listOf(trackGroups[groupIndex].tracks[trackIndex].id), schedules)
            }
        }
        return plan.groups()
    }

    // 일정 하나. id는 이 활동의 일정에서 찾는다. 상태 선택지도 같은 방식인데, 고치는 일정의 선택지 안에서만 찾는다
    // (다른 일정의 선택지를 옮겨 올 수 없다). 단계는 본문 선발 단계의 자리로 가리킨다
    private fun schedule(
        draft: ScheduleDraft,
        known: Map<ScheduleId, Schedule>,
        stages: List<StageDefinition>,
        path: String,
    ): Schedule {
        val existing = draft.id?.let { known[it] ?: throw unknownId("$path.id") }
        val knownOptions = existing?.statusOptions.orEmpty().map { it.id }.toSet()
        return Schedule.create(
            id = existing?.id ?: UUID.randomUUID(),
            phase = draft.phase,
            title = draft.title,
            from = draft.from,
            to = draft.to,
            dateLabel = draft.dateLabel,
            statusOptions = draft.statusOptions.mapIndexed { optionIndex, option ->
                if (option.id != null && option.id !in knownOptions) {
                    throw unknownId("$path.statusOptions[$optionIndex].id")
                }
                StatusOption.create(option.id ?: UUID.randomUUID(), option.kind, option.label)
            },
            place = draft.place,
            onlineUrl = draft.onlineUrl,
            repeat = draft.repeat,
            stage = draft.stage?.let {
                StageRef(stages.getOrNull(it.index)?.id ?: throw unknownId("$path.stage.index"), it.role)
            },
        )
    }

    // 본문의 구분 묶음을 도메인 묶음으로 바꾼다. id는 원래 있던 부모 안에서만 찾는다: 묶음은 이 활동, 항목은 같은 묶음
    // (항목을 다른 묶음으로 옮길 수 없다)
    private fun trackGroups(drafts: List<TrackGroupDraft>, current: List<TrackGroup>): List<TrackGroup> {
        val known = current.associateBy { it.id }
        return drafts.mapIndexed { index, draft ->
            val path = "trackGroups[$index]"
            val existing = draft.id?.let { known[it] ?: throw unknownId("$path.id") }
            val knownTracks = existing?.tracks.orEmpty().associateBy { it.id }
            // 트랙 설정(가리기 · 트랙별 정원)은 본문에 없다: 있던 묶음 · 항목의 값을 그대로 둔다(docs/api/activity.md "트랙 설정").
            // 방식을 바꿔 그 설정을 둘 수 없게 되면 뗀다(골라 담기의 가리기, "지원할 때 고름"이 아닌 구분의 정원)
            TrackGroup.create(
                id = existing?.id ?: UUID.randomUUID(),
                label = draft.label,
                name = draft.name,
                icon = draft.icon,
                tracks = draft.tracks.mapIndexed { trackIndex, track ->
                    if (track.id != null && track.id !in knownTracks) throw unknownId("$path.tracks[$trackIndex].id")
                    Track.create(
                        id = track.id ?: UUID.randomUUID(),
                        name = track.name,
                        overrides = with(track.overrides) {
                            TrackOverrides.create(place, eligibility, preferredEligibility, fee, benefits, period)
                        },
                        capacity = track.id?.let {
                            knownTracks[it]?.capacity
                        }?.takeIf { draft.mode == TrackMode.APPLY },
                    )
                },
                mode = draft.mode,
                hideOtherTracks = existing?.hideOtherTracks == true && draft.mode != TrackMode.PICK,
            )
        }
    }

    // 장소 정규화(docs/api/place.md "정규화", D-48): 활동 · 구분 항목 · 일정의 장소 가운데 글자 주소만 있는 것에 좌표 · 짧은 꼴 · 시 · 도를 채운다.
    // 보낸 값이 먼저라 빈 칸만 채우고, 다 찬 장소(검색해서 고른 장소)는 바깥 API를 부르지 않는다.
    // 활동 행 잠금 앞에서 부른다(바깥 호출 동안 다른 고치기를 막지 않게)
    private fun located(draft: ActivityDraft) = draft.copy(
        place = placeLocator.locate(draft.place),
        schedules = draft.schedules.map(::located),
        trackGroups = draft.trackGroups.map { group ->
            group.copy(
                tracks = group.tracks.map {
                    it.copy(
                        overrides = it.overrides.copy(
                            place = placeLocator.locate(it.overrides.place),
                            schedules = it.overrides.schedules.map { track ->
                                track.copy(schedule = located(track.schedule))
                            },
                        ),
                    )
                },
            )
        },
        scheduleGroups = draft.scheduleGroups.map { group -> group.copy(schedules = group.schedules.map(::located)) },
    )

    // 일정의 시 · 도 · 시 · 군 · 구도 저장한다(지역 색인: 활동 장소가 없으면 일정 장소로 거른다)
    private fun located(schedule: ScheduleDraft) = schedule.copy(place = placeLocator.locate(schedule.place))

    // 응답 모양: 프로그램(조직 사슬·활동 개수)과 지금의 모집 상태를 붙인다. 프로그램은 외래 키가 있어 늘 찾는다
    // (만들기·고치기는 방금 쓴 행의 외래 키가 그 프로그램을 잡고 있다)
    private fun view(activity: Activity): ActivityView {
        val now = seoulNow()
        val program = programService.find(listOf(activity.programId), now).getValue(activity.programId)
        return ActivityView(activity, program, activity.recruitmentStatus(now))
    }

    // 쪽 번호·크기를 확인하고 그 쪽 첫 활동의 위치를 돌려준다
    private fun offsetOf(page: Int, size: Int): Long {
        if (page < 0) throw InvalidInputException("요청 값이 올바르지 않습니다: page")
        if (size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        return page.toLong() * size
    }

    private fun unknownId(field: String) = InvalidInputException("요청 값이 올바르지 않습니다: $field")

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    // 모집 상태의 기준 시각: 서울 벽시계 시각을 분까지(docs/api/activity.md "모집 상태"). 서버의 시간대와 상관없다
    private fun seoulNow() = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)

    private fun notFound(id: ActivityId) = NotFoundException("활동을 찾을 수 없습니다", "Activity not found: $id")

    private companion object {
        const val MAX_PAGE_SIZE = 100
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}
