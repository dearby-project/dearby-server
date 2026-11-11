package io.wid.dearby.application.authority.required

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.authority.Grant
import io.wid.dearby.domain.authority.GrantId
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Role
import io.wid.dearby.domain.authority.RoleId
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.authority.ScopeChain
import io.wid.dearby.domain.program.ProgramId
import java.time.OffsetDateTime

// 역할 · 역할 부여 저장소와 범위 사슬 읽기(#136). 구현은 adaptor/persistence. 조직 · 프로그램 · 활동 표는 읽기만 한다
@Suppress("TooManyFunctions") // 함수 하나가 쿼리 하나다
interface AuthorityRepository {

    // scope와 그 위쪽 사슬(활동 → 프로그램 → 조직 → 상위 조직 …). 없는 범위면 null
    fun findChain(scope: Scope): ScopeChain?

    // 탈퇴했거나 없는 계정인지
    fun isWithdrawn(userId: UserId): Boolean

    // userId가 scopes 가운데 어느 범위에서 받은 부여 전부
    fun findGrants(userId: UserId, scopes: Collection<Scope>): List<Grant>

    // scopes에 정의된 역할과 개설자 역할. 정의한 범위가 위쪽인 것부터(scopes의 뒤쪽부터), 같은 범위 안에서는 이름 순
    fun findRoles(scopes: List<Scope>): List<Role>

    fun findRole(id: RoleId): Role?

    // 역할 행을 잠그고(select for update) 읽는다. 고치기 · 지우기와 부여가 차례를 정한다
    fun findRoleForUpdate(id: RoleId): Role?

    fun createRole(role: Role, at: OffsetDateTime)

    fun updateRole(role: Role, at: OffsetDateTime)

    fun deleteRole(id: RoleId)

    // 그 역할의 부여 수(어느 범위든)
    fun countAssignments(roleId: RoleId): Int

    // 그 범위에 바로 한 부여(위쪽 범위의 부여는 빼고). 만든 순
    fun findAssignments(scope: Scope): List<Grant>

    fun findAssignment(id: GrantId): Grant?

    /**
     * 부여를 저장한다.
     * @throws InvalidInputException 사용자가 없을 때
     * @throws ConflictException 같은 사람에게 같은 범위의 같은 역할이 이미 있을 때(ALREADY_ASSIGNED)
     */
    @Throws(InvalidInputException::class, ConflictException::class)
    fun createAssignment(grant: Grant, at: OffsetDateTime)

    fun deleteAssignment(id: GrantId)

    // 그 범위에 바로 한 개설자 부여 가운데 탈퇴하지 않은 사람의 것을 잠그고(select for update) 읽는다. 개설자 둘이 동시에 서로를 내려도 한 명은 남는다
    fun lockFounders(scope: Scope): List<GrantId>

    // 목록 조회용 SQL 판정: userId가 permission을 가진 프로그램 · 활동의 id. AuthorityService.allows와 결과가 같아야 한다
    // (운영자는 부르는 쪽이 따로 다룬다)
    fun findProgramIdsAllowing(userId: UserId, permission: Permission): List<ProgramId>

    fun findActivityIdsAllowing(userId: UserId, permission: Permission): List<ActivityId>
}
