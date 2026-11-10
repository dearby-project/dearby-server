package io.wid.dearby.application.program.required

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.Program
import io.wid.dearby.domain.program.ProgramId
import java.time.OffsetDateTime

// 프로그램 저장소(프로그램과 붙인 태그). 구현은 adaptor/persistence
interface ProgramRepository {

    fun findById(id: ProgramId): Program?

    // 고치기 전에 행을 잠그고(select for update) 읽는다. 트랜잭션이 끝날 때까지 같은 프로그램의 다른 고치기·지우기는 기다린다
    fun findForUpdate(id: ProgramId): Program?

    // 이름 순 목록에서 offset번째부터 limit개. organizationId가 있으면 그 조직에 바로 딸린 프로그램만
    fun findPage(organizationId: OrganizationId?, offset: Long, limit: Int): List<Program>

    fun count(organizationId: OrganizationId?): Int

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
