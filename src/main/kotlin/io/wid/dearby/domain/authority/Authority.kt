package io.wid.dearby.domain.authority

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import java.util.UUID

typealias GrantId = UUID

// 역할 부여 한 건: userId는 scope와 그 아래에서 role의 권한을 갖는다
data class Grant(val id: GrantId, val userId: UserId, val role: Role, val scope: Scope)

// 권한 판정(#136). 판정은 이 클래스 한 곳에서 한다(목록 조회의 SQL 판정은 JooqAuthorityRepository가 같은 규칙을 한 벌 더 둔 것이다).
// user는 판정받는 사람이고(null이면 비로그인, deletedAt이 있으면 탈퇴), grants는 그 사람의 부여다(사슬 밖의 것은 무시한다).
// 운영자(계정 역할 ADMIN)는 이 체계 밖에서 전부 허용한다. 허용만 있고 여러 역할의 권한은 합집합이다
class Authority(private val user: User?, private val grants: List<Grant>) {

    val admin: Boolean get() = user != null && UserRole.ADMIN in user.roles

    private val active: Boolean get() = user != null && !user.withdrawn

    // chain의 범위와 그 위쪽에서 받은 역할의 권한 합. 운영자는 전체, 비로그인 · 탈퇴는 없음
    fun permissions(chain: ScopeChain): Set<Permission> = when {
        admin -> Permission.entries.toSet()
        !active -> emptySet()
        else -> grantsIn(chain).flatMap { it.role.granted }.toSet()
    }

    fun allows(permission: Permission, chain: ScopeChain) = permission in permissions(chain)

    // chain의 범위나 그 위쪽에서 개설자 역할을 받았는지. 지우기는 개설자와 운영자만 한다(권한 목록 밖, #136)
    fun founderIn(chain: ScopeChain) = admin || (active && grantsIn(chain).any { it.role.founder })

    /**
     * permission이 없으면 403.
     * @throws ForbiddenException 허용되지 않을 때
     */
    @Throws(ForbiddenException::class)
    fun require(permission: Permission, chain: ScopeChain) {
        if (!allows(permission, chain)) throw denied("${permission.key} at ${chain.target}")
    }

    /**
     * 개설자(사슬 위쪽 포함)나 운영자가 아니면 403.
     * @throws ForbiddenException 허용되지 않을 때
     */
    @Throws(ForbiddenException::class)
    fun requireFounder(chain: ScopeChain) {
        if (!founderIn(chain)) throw denied("founder at ${chain.target}")
    }

    /**
     * role을 chain.target 범위에 부여할 수 있는지. 역할은 그 범위나 위쪽 범위에 정의된 것이어야 하고(다른 계층의 역할은 400),
     * 부여하는 사람은 role.assign이 있고 그 범위에서 가진 권한이 역할의 권한을 모두 덮어야 한다(자기보다 큰 권한은 줄 수 없다).
     * 개설자 역할은 개설자(위쪽 범위 포함)나 운영자만 준다.
     * 운영자가 관리하는 범위(collected)에서는 운영자만 부여한다.
     * @throws InvalidInputException 역할이 이 범위에서 보이지 않을 때
     * @throws ForbiddenException 부여할 수 없을 때
     */
    @Throws(InvalidInputException::class, ForbiddenException::class)
    fun requireCanAssign(role: Role, chain: ScopeChain) {
        if (role.scope != null && role.scope !in chain) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: roleId", "Role ${role.id} not visible at ${chain.target}")
        }
        requireCanGive(role.granted, Permission.ROLE_ASSIGN, chain)
        requireFounderToGive(role, chain)
    }

    /**
     * grant를 회수할 수 있는지. 부여와 같은 권한이 필요하다(자기보다 큰 역할은 회수할 수 없고 개설자는 개설자만 거둔다). 개설자 역할이면 같은 범위에
     * 다른 개설자가 있어야 한다(마지막 개설자는 운영자도 내리지 않는다: 개설자를 먼저 더한다).
     * otherFounders는 같은 범위에 개설자 역할을 받은 다른 부여 수다.
     * @throws ForbiddenException 회수할 수 없을 때
     * @throws ConflictException 마지막 개설자일 때(LAST_FOUNDER)
     */
    @Throws(ForbiddenException::class, ConflictException::class)
    fun requireCanRevoke(grant: Grant, chain: ScopeChain, otherFounders: Int) {
        requireCanGive(grant.role.granted, Permission.ROLE_ASSIGN, chain)
        requireFounderToGive(grant.role, chain)
        if (grant.role.founder && otherFounders == 0) {
            throw ConflictException("마지막 개설자는 내릴 수 없습니다", "Last founder at ${grant.scope}", "LAST_FOUNDER")
        }
    }

    /**
     * chain.target 범위에서 권한 묶음 touched(만들거나 고치는 역할의 옛 · 새 권한)를 다루는 역할을 만들거나 고치거나 지울 수 있는지.
     * role.manage가 있고 가진 권한이 touched를 덮어야 한다(자기 역할에 권한을 더해 스스로 키울 수 없다).
     * @throws ForbiddenException 다룰 수 없을 때
     */
    @Throws(ForbiddenException::class)
    fun requireCanManageRoles(touched: Set<Permission>, chain: ScopeChain) {
        requireCanGive(touched, Permission.ROLE_MANAGE, chain)
    }

    private fun requireCanGive(given: Set<Permission>, needed: Permission, chain: ScopeChain) {
        if (admin) return
        if (chain.collected) throw denied("collected scope ${chain.target}")
        val held = permissions(chain)
        if (needed !in held || !held.containsAll(given)) throw denied("${needed.key} over $given at ${chain.target}")
    }

    // 개설자는 13개 권한보다 크다(지우기, 마지막 개설자 보호). 권한을 모두 모은 사람이라도 개설자가 아니면 개설자를 주거나 거두지 못한다
    private fun requireFounderToGive(role: Role, chain: ScopeChain) {
        if (role.founder && !founderIn(chain)) throw denied("founder role by non-founder at ${chain.target}")
    }

    private fun grantsIn(chain: ScopeChain) = grants.filter { it.userId == user?.id && it.scope in chain }

    private fun denied(logMessage: String) =
        ForbiddenException("이 작업을 할 권한이 없습니다", "Permission denied for ${user?.id}: $logMessage")

    companion object {

        /**
         * 범위에 새 역할 이름을 쓸 수 있는지. 그 범위와 위쪽에 정의된 역할(visible, 개설자 포함)과 같은 이름은 쓸 수 없다
         * (대소문자 무시). 고치는 역할 자신(except)은 뺀다.
         * @throws ConflictException 같은 이름이 있을 때(ROLE_NAME_TAKEN)
         */
        @Throws(ConflictException::class)
        fun requireNameFree(name: String, visible: List<Role>, except: RoleId? = null) {
            if (visible.any { it.id != except && it.sameName(name) }) {
                throw ConflictException("같은 이름의 역할이 있습니다", "Role name taken: $name", "ROLE_NAME_TAKEN")
            }
        }

        /**
         * 역할을 지울 수 있는지. 개설자 역할과 부여된 사람이 있는 역할은 지울 수 없다.
         * @throws ConflictException 개설자 역할일 때(FOUNDER_ROLE), 부여가 있을 때(ROLE_IN_USE)
         */
        @Throws(ConflictException::class)
        fun requireDeletable(role: Role, assignments: Int) {
            role.requireNotFounder()
            if (assignments > 0) {
                throw ConflictException("부여된 사람이 있는 역할은 지울 수 없습니다", "Role in use: ${role.id}", "ROLE_IN_USE")
            }
        }
    }
}
