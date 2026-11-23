package io.wid.dearby.application.activity.required

import io.wid.dearby.application.activity.ActivityBrowseFilter
import io.wid.dearby.application.activity.ActivityLocationFilter
import io.wid.dearby.application.activity.ActivitySummary
import io.wid.dearby.application.activity.DiscoverPosition
import io.wid.dearby.application.activity.DiscoverRow
import io.wid.dearby.application.activity.RegionActivityCounts
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.CollectionSource
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.program.ProgramId
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.util.UUID

// 활동 저장소(활동과 그 일정·상태 선택지, 구분 묶음·항목·항목 일정). 구현은 adaptor/persistence
@Suppress("TooManyFunctions") // 함수 하나가 쿼리 하나다
interface ActivityRepository {

    // ids 가운데 있는 활동(한 건 조회, 내 활동 목록이 담은 활동을 한 번에 읽을 때). 순서는 정하지 않는다
    fun findByIds(ids: Collection<ActivityId>): List<Activity>

    // 사용자 기록(내 활동, #104)을 쓰기 전에 활동 행을 key share로 잠그고 읽는다. 트랜잭션이 끝날 때까지 그 활동의 고치기·지우기
    // (활동 행을 for update로 잡는다)가 기다리므로, 읽은 일정·선택지·항목이 검증과 저장 사이에 지워지지 않는다. 사용자끼리는 막지 않는다
    fun findForKeyShare(id: ActivityId): Activity?

    // 앱 참여 신청 · 결정 전에 활동 행을 잠그고(for no key update) 읽는다(#117). 신청 · 결정끼리는 차례가 정해지고(정원 셈),
    // 관리자 고치기(for update)와도 차례가 정해지지만 다른 사용자의 담기(key share)는 막지 않는다
    fun findForNoKeyUpdate(id: ActivityId): Activity?

    // 그 일정(기본 일정이나 항목 일정)이 딸린 활동의 id. 없는 일정이면 null
    fun findIdBySchedule(scheduleId: ScheduleId): ActivityId?

    // 자동 수집의 출처(활동의 출처 링크 · 수집 시각)와 일정마다의 원문 링크를 적는다(docs/api/collection.md "활동에 싣는 수집 정보").
    // 일정은 이 활동의 것만 고치고 scheduleSourceUrls에 없는 일정의 링크는 그대로 둔다. source가 null이면 활동의 출처는 그대로 둔다
    fun saveCollectionSource(id: ActivityId, source: CollectionSource?, scheduleSourceUrls: Map<ScheduleId, String>)

    // 고치기 전에 활동 행을 잠그고(select for update) 읽는다. 트랜잭션이 끝날 때까지 같은 활동의 다른 고치기·지우기는 기다린다
    fun findForUpdate(id: ActivityId): Activity?

    // 그 프로그램의 활동을 최근에 만든 순으로 offset번째부터 limit개
    fun findPage(programId: ProgramId, offset: Long, limit: Int): List<Activity>

    fun count(programId: ProgramId): Int

    // 공개 목록(#97): 모집 상태가 status인 활동(null이면 OPEN → UPCOMING → CLOSED 순으로 모두)을 그 상태의 순서대로
    // offset번째부터 limit개. programId가 있으면 그 프로그램의 것만. CLOSED는 지난 3년 안의 것만. now는 서울 시각(분까지)
    fun findSummaries(
        status: RecruitmentStatus?,
        programId: ProgramId?,
        now: LocalDateTime,
        offset: Long,
        limit: Int,
        filter: ActivityBrowseFilter = ActivityBrowseFilter.PUBLIC,
    ): List<ActivitySummary>

    fun countSummaries(
        status: RecruitmentStatus?,
        programId: ProgramId?,
        now: LocalDateTime,
        filter: ActivityBrowseFilter = ActivityBrowseFilter.PUBLIC,
    ): Int

    // 발견 목록(docs/api/discover.md): 공개 프로그램마다 대표 회차 하나(모집 중인 회차 가운데 마감이 가장 가까운 것, 없으면 모집 예정인
    // 회차 가운데 시작이 가장 가까운 것, 없으면 가장 최근 기수). 모집 중인 줄을 마감이 가까운 순으로, 이어서 모집 예정인 줄을 시작이
    // 가까운 순으로, 이어서 지난 시리즈의 줄을 최근 기수 순으로 낸다. status는 OPEN · UPCOMING · CLOSED(null이면 셋 다), tagId가 있으면
    // 그 태그를 붙인 프로그램만, after가 있으면 그 자리 뒤부터 limit개.
    // location이 있으면 대표 회차를 그 조건에 맞는 활동 가운데서 고르고, 거리 순이면 대표 회차의 거리 순이다(지역 색인)
    fun findDiscoverRows(
        status: RecruitmentStatus?,
        tagId: UUID?,
        now: LocalDateTime,
        after: DiscoverPosition?,
        limit: Int,
        location: ActivityLocationFilter = ActivityLocationFilter.NONE,
    ): List<DiscoverRow>

    fun countDiscoverRows(
        status: RecruitmentStatus?,
        tagId: UUID?,
        now: LocalDateTime,
        location: ActivityLocationFilter = ActivityLocationFilter.NONE,
    ): Int

    // 지역 목록의 활동 수(지역 색인): 공개 목록(findSummaries의 기본 조건)에 나오는 활동을 위치(activity_locations)의 시 · 도마다,
    // 시 · 도 + 시 · 군 · 구마다, 온라인으로 센다. 한 활동이 여러 곳에 있으면 모두에 하나씩 센다
    fun countByRegion(now: LocalDateTime): RegionActivityCounts

    /**
     * 활동과 일정·상태 선택지를 저장한다. 시각은 application이 정해 넘긴다.
     * @throws InvalidInputException 프로그램이 없을 때
     * @throws ConflictException 그 프로그램에 같은 이름의 활동이 있을 때(ACTIVITY_NAME_TAKEN)
     */
    @Throws(InvalidInputException::class, ConflictException::class)
    fun create(activity: Activity, at: OffsetDateTime)

    /**
     * 활동의 값을 모두 바꾼다. findForUpdate로 잠근 활동을 고친 것을 넘긴다. 일정·상태 선택지·묶음·항목은 id가 같은 행을 그대로 두고 고치며
     * (그 행을 가리키는 다른 표의 행이 남는다), 새 id는 넣고, 넘긴 활동에 없는 행은 지운다.
     * @throws InvalidInputException 프로그램이 없을 때
     * @throws ConflictException 그 프로그램에 같은 이름의 다른 활동이 있을 때(ACTIVITY_NAME_TAKEN), 사용자가 고른 일정·선택지를
     *   지울 때(SCHEDULE_IN_USE·STATUS_OPTION_IN_USE. 서비스가 먼저 보므로 외래 키가 막는 마지막 방어다)
     */
    @Throws(InvalidInputException::class, ConflictException::class)
    fun update(activity: Activity, at: OffsetDateTime)

    /**
     * 활동을 지운다(일정·상태 선택지·구분도 함께). 없는 활동이면 false.
     * @throws ConflictException 그 활동의 참가 기록이 있을 때(HAS_PARTICIPATIONS)
     */
    @Throws(ConflictException::class)
    fun delete(id: ActivityId): Boolean
}
