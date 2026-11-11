package io.wid.dearby.application.program.required

import io.wid.dearby.application.program.ActivityCounts
import io.wid.dearby.application.program.ProgramActivityStats
import io.wid.dearby.application.program.ProgramListFilter
import io.wid.dearby.application.program.ProgramOpener
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.Program
import io.wid.dearby.domain.program.ProgramId
import java.time.LocalDateTime
import java.time.OffsetDateTime

// 프로그램 저장소(프로그램과 붙인 태그). 구현은 adaptor/persistence
interface ProgramRepository {

    fun findById(id: ProgramId): Program?

    // 고치기 전에 행을 잠그고(select for update) 읽는다. 트랜잭션이 끝날 때까지 같은 프로그램의 다른 고치기·지우기는 기다린다
    fun findForUpdate(id: ProgramId): Program?

    // ids 가운데 있는 프로그램을 이름 순(같으면 id 순, findPage와 같은 정렬)으로. 없는 id는 빠진다
    fun findByIds(ids: Collection<ProgramId>): List<Program>

    // organizationId가 없으면 이름 순 목록에서 offset번째부터 limit개. 있으면 그 조직에 바로 딸린 프로그램만이고
    // 최근 활동 순이다(가장 늦은 활동 기준일 내림차순, 활동 날짜가 없는 프로그램은 끝, 그다음 이름 순, #97)
    fun findPage(organizationId: OrganizationId?, filter: ProgramListFilter, offset: Long, limit: Int): List<Program>

    fun count(organizationId: OrganizationId?, filter: ProgramListFilter): Int

    // 연 사람의 프로필 요약(사용자가 연 프로그램의 host, #117). 탈퇴했거나 프로필이 없는 사람은 빠진다
    fun findOpeners(userIds: Collection<UserId>): Map<UserId, ProgramOpener>

    // 프로그램마다 활동 개수와 가장 늦은 활동 기준일(#97). activities 표를 읽기만 한다. 활동이 없는 프로그램은 빠진다.
    // now는 서울 벽시계 시각(분까지)
    fun findActivityStats(ids: Collection<ProgramId>, now: LocalDateTime): Map<ProgramId, ProgramActivityStats>

    // 그 조직에 바로 딸린 모든 프로그램의 활동 개수 합
    fun countActivities(organizationId: OrganizationId, now: LocalDateTime): ActivityCounts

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
