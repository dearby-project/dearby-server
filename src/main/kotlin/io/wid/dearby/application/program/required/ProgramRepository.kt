package io.wid.dearby.application.program.required

import io.wid.dearby.application.program.ActivityCounts
import io.wid.dearby.application.program.DiscoverFieldCounts
import io.wid.dearby.application.program.ProgramActivityStats
import io.wid.dearby.application.program.ProgramListFilter
import io.wid.dearby.application.program.ProgramOpener
import io.wid.dearby.application.program.ProgramScope
import io.wid.dearby.application.program.RecruitingOrganization
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.program.Program
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.tag.TagId
import java.time.LocalDateTime
import java.time.OffsetDateTime

// 프로그램 저장소(프로그램과 붙인 태그). 구현은 adaptor/persistence
@Suppress("TooManyFunctions") // 함수 하나가 쿼리 하나다
interface ProgramRepository {

    fun findById(id: ProgramId): Program?

    // 고치기 전에 행을 잠그고(select for update) 읽는다. 트랜잭션이 끝날 때까지 같은 프로그램의 다른 고치기·지우기는 기다린다
    fun findForUpdate(id: ProgramId): Program?

    // ids 가운데 있는 프로그램을 이름 순(같으면 id 순, findPage와 같은 정렬)으로. 없는 id는 빠진다
    fun findByIds(ids: Collection<ProgramId>): List<Program>

    // 범위(scope) 안의 프로그램을 offset번째부터 limit개. 모든 프로그램(All)은 이름 순이고, 조직 · 지역 · 분야는
    // 최근 활동 순이다(가장 늦은 활동 기준일 내림차순, 활동 날짜가 없는 프로그램은 끝, 그다음 이름 순, #97).
    // now는 서울 벽시계 시각(분까지)이고 지역의 공개 목록 창에 쓴다
    fun findPage(
        scope: ProgramScope,
        filter: ProgramListFilter,
        now: LocalDateTime,
        offset: Long,
        limit: Int,
    ): List<Program>

    fun count(scope: ProgramScope, filter: ProgramListFilter, now: LocalDateTime): Int

    // 연 사람의 프로필 요약(사용자가 연 프로그램의 host, #117). 탈퇴했거나 프로필이 없는 사람은 빠진다
    fun findOpeners(userIds: Collection<UserId>): Map<UserId, ProgramOpener>

    // 프로그램마다 활동 개수와 가장 늦은 활동 기준일(#97). activities 표를 읽기만 한다. 활동이 없는 프로그램은 빠진다.
    // now는 서울 벽시계 시각(분까지)
    fun findActivityStats(ids: Collection<ProgramId>, now: LocalDateTime): Map<ProgramId, ProgramActivityStats>

    // 범위 안의 모든 공개 프로그램(listed)의 활동 개수 합. 지역은 그 시 · 도의 활동만 센다
    fun countActivities(scope: ProgramScope, now: LocalDateTime): ActivityCounts

    // 태그마다 그 태그를 붙인 공개 프로그램 수(ProgramScope.InField와 같은 규칙, #106). 붙인 공개 프로그램이 없는 태그는 빠진다
    fun countByTag(): Map<TagId, Int>

    // 태그마다 그 태그를 붙인 공개 프로그램 가운데 공개 목록 창 안의 활동(RecruitmentConditions.listed)이 있는 것의 수와, 그 가운데
    // 모집 중이거나 모집 예정인 활동이 있는 것의 수(발견의 분야 칩, docs/api/discover.md "분야"). 앞의 수는 그 분야로 거른 발견 목록의
    // 줄 수와 같다. 그런 프로그램이 없는 태그는 빠진다
    fun countDiscoverByTag(now: LocalDateTime): Map<TagId, DiscoverFieldCounts>

    // 공개 프로그램의 모집 중이거나 모집 예정인 활동이 있는 조직(그 프로그램을 바로 여는 조직)을 그 활동이 많은 순(같으면 이름 순)으로
    // offset번째부터 limit개. tagId가 있으면 그 태그를 붙인 프로그램만 센다(docs/api/discover.md "조직")
    fun findRecruitingOrganizations(
        tagId: TagId?,
        now: LocalDateTime,
        offset: Long,
        limit: Int,
    ): List<RecruitingOrganization>

    fun countRecruitingOrganizations(tagId: TagId?, now: LocalDateTime): Int

    /**
     * 프로그램과 붙인 태그를 저장한다. 시각은 application이 정해 넘긴다.
     * @throws InvalidInputException 조직이나 태그가 없을 때
     * @throws ConflictException 그 조직에 같은 이름의 프로그램이 있을 때(PROGRAM_NAME_TAKEN)
     */
    @Throws(InvalidInputException::class, ConflictException::class)
    fun create(program: Program, at: OffsetDateTime)

    /**
     * 프로그램의 값과 붙인 태그를 모두 바꾼다. findForUpdate로 잠근 프로그램을 넘긴다.
     * @throws InvalidInputException 조직이나 태그가 없을 때
     * @throws ConflictException 그 조직에 같은 이름의 다른 프로그램이 있을 때(PROGRAM_NAME_TAKEN)
     */
    @Throws(InvalidInputException::class, ConflictException::class)
    fun update(program: Program, at: OffsetDateTime)

    /**
     * 프로그램을 지운다(붙인 태그도 함께). 없는 프로그램이면 false.
     * @throws ConflictException 이 프로그램에 활동이 있을 때(HAS_ACTIVITIES)
     */
    @Throws(ConflictException::class)
    fun delete(id: ProgramId): Boolean
}
