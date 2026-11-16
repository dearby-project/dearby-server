package io.wid.dearby.application.authority

import io.wid.dearby.application.authority.required.AuthorityRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.authority.Authority
import io.wid.dearby.domain.authority.Grant
import io.wid.dearby.domain.authority.GrantId
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Role
import io.wid.dearby.domain.authority.RoleId
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.authority.ScopeChain
import io.wid.dearby.domain.authority.ScopeLevel
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 권한 판정과 역할 · 역할 부여 관리(#136, docs/api/role.md). 조직 · 프로그램 · 활동의 쓰기가 이 서비스로 판정한다(그쪽이 이 서비스를
// 한 방향으로 부르고 이 서비스는 그쪽 서비스를 모른다. 범위 사슬은 저장소가 그 표를 읽기만 해서 만든다).
// 판정 규칙은 Authority에 있고 여기서는 범위 사슬과 그 사람의 부여를 읽어 넘긴다. 운영자(ADMIN)는 DB를 읽지 않고 통과한다
// (운영자의 동작은 이 체계 전과 같다: 없는 범위의 400 · 404도 부르는 쪽이 지금처럼 낸다)
@Service
@Suppress("TooManyFunctions") // API 하나에 함수 하나다
class AuthorityService(private val authorityRepository: AuthorityRepository) {

    /**
     * 판정: user가 scope에서 permission을 가졌는지. 비로그인 · 탈퇴는 거부, 운영자는 허용. 없는 범위면 false.
     */
    @Transactional(readOnly = true)
    fun allows(user: User?, permission: Permission, scope: Scope): Boolean {
        if (isAdmin(user)) return true
        val chain = authorityRepository.findChain(scope) ?: return false
        return authorityOf(user, chain).allows(permission, chain)
    }

    /**
     * scope에서 permission이 없으면 403.
     * @throws NotFoundException 운영자가 아니고 범위가 없을 때
     * @throws ForbiddenException 허용되지 않을 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    @Transactional(readOnly = true)
    fun require(user: User, permission: Permission, scope: Scope) {
        if (isAdmin(user)) return
        val chain = chainOf(scope)
        authorityOf(user, chain).require(permission, chain)
    }

    /**
     * parent 범위 안에 새로 만들 권한(program.create · activity.create)이 없으면 403. 없는 parent는 지금의 만들기처럼 400이다.
     * @throws InvalidInputException 운영자가 아니고 parent가 없을 때
     * @throws ForbiddenException 허용되지 않을 때
     */
    @Throws(InvalidInputException::class, ForbiddenException::class)
    @Transactional(readOnly = true)
    fun requireToCreateIn(user: User, permission: Permission, parent: Scope) {
        if (isAdmin(user)) return
        val chain = authorityRepository.findChain(parent)
            ?: throw InvalidInputException("${parent.level.label}을 찾을 수 없습니다", "Scope not found: $parent")
        authorityOf(user, chain).require(permission, chain)
    }

    /**
     * 개설자(위쪽 범위의 개설자 포함)나 운영자가 아니면 403. 지우기에 쓴다(권한 목록 밖, #136).
     * @throws NotFoundException 운영자가 아니고 범위가 없을 때
     * @throws ForbiddenException 허용되지 않을 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    @Transactional(readOnly = true)
    fun requireFounder(user: User, scope: Scope) {
        if (isAdmin(user)) return
        val chain = chainOf(scope)
        authorityOf(user, chain).requireFounder(chain)
    }

    /**
     * 운영자만 하는 바꾸기(조직 · 프로그램 · 활동을 다른 상위로 옮기기)에 부른다. 옮기면 위쪽에서 내려오는 역할이 바뀌므로
     * 권한으로 열지 않았다.
     * @throws ForbiddenException 운영자가 아닐 때
     */
    @Throws(ForbiddenException::class)
    fun requireAdminToMove(user: User) {
        if (!isAdmin(user)) throw ForbiddenException("옮기기는 운영자만 할 수 있습니다", "Move by non-admin ${user.id}")
    }

    /**
     * 운영자만 하는 조직 분류 바꾸기(종류 · 학교 세부 · 식별 번호 · 연도별 표시, #176)에 부른다. 공개 데이터와 공식 기록에서 오는 값이라
     * 조직 고치기 권한(organization.edit)으로 열지 않았다.
     * @throws ForbiddenException 운영자가 아닐 때
     */
    @Throws(ForbiddenException::class)
    fun requireAdminToClassify(user: User) {
        if (!isAdmin(user)) {
            throw ForbiddenException("종류 · 식별 번호 · 연도별 표시는 운영자만 바꿀 수 있습니다", "Classify by non-admin ${user.id}")
        }
    }

    // 운영자가 아닌 사람이 프로그램 · 활동을 만들면 그 범위의 개설자 역할을 준다. 만들기와 같은 트랜잭션에서 부른다
    fun grantFounderIfMember(user: User, scope: Scope) {
        if (isAdmin(user)) return
        authorityRepository.createAssignment(Grant(UUID.randomUUID(), user.id, founderRole(), scope), now())
    }

    // 그 범위에서 user가 가진 권한과 개설자인지(화면이 고치기 · 지우기 단추를 보일지 정한다)
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun myPermissions(user: User, scope: Scope): MyPermissions {
        val chain = chainOf(scope)
        val authority = authorityOf(user, chain)
        return MyPermissions(authority.permissions(chain), authority.founderIn(chain))
    }

    // 목록 조회용 SQL 판정: user가 받은 부여로 permission을 가진 프로그램(운영자도 자기 부여만 본다. 운영자의 전체 권한은 넣지 않는다)
    @Transactional(readOnly = true)
    fun programIdsGranting(userId: UserId, permission: Permission): List<ProgramId> =
        authorityRepository.findProgramIdsAllowing(userId, permission)

    /**
     * 그 범위에서 보이는 역할: 개설자 역할, 위쪽 범위에 정의한 역할, 이 범위에 정의한 역할(계승은 조회다).
     * role.manage나 role.assign이 있어야 본다.
     * @throws NotFoundException 범위가 없을 때
     * @throws ForbiddenException 둘 다 없을 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    @Transactional(readOnly = true)
    fun roles(user: User, scope: Scope): List<Role> {
        val chain = chainOf(scope)
        requireAny(authorityOf(user, chain), chain)
        return authorityRepository.findRoles(chain.path)
    }

    /**
     * 범위에 역할을 만든다. 같은 범위나 위쪽 범위의 역할과 같은 이름은 쓸 수 없다.
     * @throws NotFoundException 범위가 없을 때
     * @throws InvalidInputException 이름이 규칙에 맞지 않거나 이 층에서 뜻이 없는 권한이 있을 때
     * @throws ForbiddenException role.manage가 없거나 자기 권한을 넘는 권한을 넣을 때, 운영자가 관리하는 범위일 때
     * @throws ConflictException 같은 이름이 있을 때(ROLE_NAME_TAKEN)
     */
    @Throws(NotFoundException::class, InvalidInputException::class, ForbiddenException::class, ConflictException::class)
    @Transactional
    fun createRole(user: User, scope: Scope, name: String, permissions: Set<Permission>): Role {
        val chain = chainOf(scope)
        val role = Role.create(UUID.randomUUID(), scope, name, permissions)
        authorityOf(user, chain).requireCanManageRoles(role.permissions, chain)
        Authority.requireNameFree(role.name, authorityRepository.findRoles(chain.path))
        authorityRepository.createRole(role, now())
        return role
    }

    /**
     * 역할의 이름과 권한을 바꾼다. 다음 판정부터 바로 반영된다(부여는 역할을 가리킨다).
     * @throws NotFoundException 역할이 없을 때
     * @throws InvalidInputException 만들기와 같다
     * @throws ForbiddenException 옛 권한이나 새 권한이 자기 권한을 넘을 때 등 만들기와 같다
     * @throws ConflictException 개설자 역할일 때(FOUNDER_ROLE), 같은 이름이 있을 때(ROLE_NAME_TAKEN)
     */
    @Throws(NotFoundException::class, InvalidInputException::class, ForbiddenException::class, ConflictException::class)
    @Transactional
    fun updateRole(user: User, id: RoleId, name: String, permissions: Set<Permission>): Role {
        val current = authorityRepository.findRoleForUpdate(id) ?: throw roleNotFound(id)
        current.requireNotFounder()
        val scope = current.scope!!
        val chain = chainOf(scope)
        val role = current.edit(name, permissions)
        authorityOf(user, chain).requireCanManageRoles(current.permissions + role.permissions, chain)
        Authority.requireNameFree(role.name, authorityRepository.findRoles(chain.path), except = id)
        authorityRepository.updateRole(role, now())
        return role
    }

    /**
     * 역할을 지운다. 부여된 사람이 있으면 지울 수 없다.
     * @throws NotFoundException 역할이 없을 때
     * @throws ForbiddenException 만들기와 같다
     * @throws ConflictException 개설자 역할일 때(FOUNDER_ROLE), 부여가 있을 때(ROLE_IN_USE)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class)
    @Transactional
    fun deleteRole(user: User, id: RoleId) {
        val current = authorityRepository.findRoleForUpdate(id) ?: throw roleNotFound(id)
        current.requireNotFounder()
        val scope = current.scope!!
        val chain = chainOf(scope)
        authorityOf(user, chain).requireCanManageRoles(current.permissions, chain)
        Authority.requireDeletable(current, authorityRepository.countAssignments(id))
        authorityRepository.deleteRole(id)
    }

    /**
     * 그 범위에 바로 한 부여. role.manage나 role.assign이 있어야 본다.
     * @throws NotFoundException 범위가 없을 때
     * @throws ForbiddenException 둘 다 없을 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    @Transactional(readOnly = true)
    fun assignments(user: User, scope: Scope): List<Grant> {
        val chain = chainOf(scope)
        requireAny(authorityOf(user, chain), chain)
        return authorityRepository.findAssignments(scope)
    }

    /**
     * 범위에서 assigneeId에게 역할을 준다. 역할 행을 잠그고 읽어 그 사이의 역할 고치기 · 지우기와 차례를 정한다.
     * @throws NotFoundException 범위가 없을 때
     * @throws InvalidInputException 역할이 없거나 이 범위에서 보이지 않을 때(다른 계층의 역할), 사용자가 없을 때
     * @throws ForbiddenException role.assign이 없거나 자기 권한을 넘는 역할일 때, 운영자가 관리하는 범위일 때
     * @throws ConflictException 이미 같은 역할을 받았을 때(ALREADY_ASSIGNED)
     */
    @Throws(NotFoundException::class, InvalidInputException::class, ForbiddenException::class, ConflictException::class)
    @Transactional
    fun assign(user: User, scope: Scope, assigneeId: UserId, roleId: RoleId): Grant {
        val chain = chainOf(scope)
        val role = authorityRepository.findRoleForUpdate(roleId)
            ?: throw InvalidInputException("요청 값이 올바르지 않습니다: roleId", "Role not found: $roleId")
        authorityOf(user, chain).requireCanAssign(role, chain)
        if (authorityRepository.isWithdrawn(assigneeId)) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: userId", "Assignee withdrawn or missing: $assigneeId")
        }
        val grant = Grant(UUID.randomUUID(), assigneeId, role, scope)
        authorityRepository.createAssignment(grant, now())
        return grant
    }

    /**
     * 부여를 거둔다. 마지막 개설자는 거둘 수 없다.
     * @throws NotFoundException 부여가 없을 때
     * @throws ForbiddenException role.assign이 없거나 자기 권한을 넘는 역할일 때, 운영자가 관리하는 범위일 때
     * @throws ConflictException 마지막 개설자일 때(LAST_FOUNDER)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class)
    @Transactional
    fun revoke(user: User, id: GrantId) {
        val grant = authorityRepository.findAssignment(id)
            ?: throw NotFoundException("역할 부여를 찾을 수 없습니다", "Role assignment not found: $id")
        val chain = chainOf(grant.scope)
        val founders = if (grant.role.founder) authorityRepository.lockFounders(grant.scope) else emptyList()
        authorityOf(user, chain).requireCanRevoke(grant, chain, founders.count { it != id })
        authorityRepository.deleteAssignment(id)
    }

    private fun requireAny(authority: Authority, chain: ScopeChain) {
        if (!authority.allows(Permission.ROLE_MANAGE, chain)) authority.require(Permission.ROLE_ASSIGN, chain)
    }

    // 그 범위(와 위쪽)에서 permission이 든 역할을 받은 사람들(알림을 받을 호스트, docs/api/team.md "알림"). 운영자 계정 역할은 세지 않는다
    @Transactional(readOnly = true)
    fun holders(scope: Scope, permission: Permission): Set<UserId> {
        val chain = authorityRepository.findChain(scope) ?: return emptySet()
        return chain.path.flatMap { authorityRepository.findAssignments(it) }
            .filter { permission in it.role.granted }
            .map { it.userId }
            .filterNot { authorityRepository.isWithdrawn(it) }
            .toSet()
    }

    // 운영자(계정 역할 ADMIN)인지. 비로그인이면 false
    fun isAdmin(user: User?) = Authority(user, emptyList()).admin

    // 판정받는 사람과 chain 위의 부여. 토큰의 사용자는 탈퇴를 모르므로 계정 행을 읽어 더한다. 운영자와 비로그인은 부여를 읽지 않는다
    private fun authorityOf(user: User?, chain: ScopeChain): Authority = when {
        user == null || isAdmin(user) -> Authority(user, emptyList())
        authorityRepository.isWithdrawn(user.id) -> Authority(user.copy(deletedAt = now()), emptyList())
        else -> Authority(user, authorityRepository.findGrants(user.id, chain.path))
    }

    private fun chainOf(scope: Scope): ScopeChain = authorityRepository.findChain(scope)
        ?: throw NotFoundException("${scope.level.label}을 찾을 수 없습니다", "Scope not found: $scope")

    private fun founderRole() = authorityRepository.findRole(Role.FOUNDER_ID) ?: error("개설자 역할 행이 없습니다(V31)")

    private fun roleNotFound(id: RoleId) = NotFoundException("역할을 찾을 수 없습니다", "Role not found: $id")

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private val ScopeLevel.label: String
        get() = when (this) {
            ScopeLevel.ORGANIZATION -> "조직"
            ScopeLevel.PROGRAM -> "프로그램"
            ScopeLevel.ACTIVITY -> "활동"
        }
}

// 그 범위에서 가진 권한과 개설자인지
data class MyPermissions(val permissions: Set<Permission>, val founder: Boolean)
