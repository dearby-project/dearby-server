package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ROLES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ROLE_ASSIGNMENTS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.authority.required.AuthorityRepository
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
import io.wid.dearby.domain.authority.ScopeLevel
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramId
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.impl.DSL.condition
import org.jooq.impl.DSL.exists
import org.jooq.impl.DSL.field
import org.jooq.impl.DSL.name
import org.jooq.impl.DSL.or
import org.jooq.impl.DSL.select
import org.jooq.impl.DSL.selectOne
import org.jooq.impl.DSL.table
import org.jooq.impl.DSL.`val`
import org.jooq.impl.SQLDataType
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

// 역할(roles) · 역할 부여(role_assignments)와 범위 사슬(#136). 조직 · 프로그램 · 활동 표는 읽기만 한다.
// 목록 조회용 SQL 판정(findProgramIdsAllowing · findActivityIdsAllowing)은 Authority.allows와 같은 규칙을 한 벌 더 둔 것이다:
// 탈퇴하지 않은 사용자가 그 범위나 위쪽 범위(위쪽 조직 사슬 포함)에서 받은 역할 가운데 하나라도 개설자이거나 그 권한을 가지면 허용.
// 바꿀 때는 둘을 함께 바꾸고 테스트 17(AuthorityDatabaseTest)이 둘이 같은지 본다
@Repository
@Suppress("TooManyFunctions") // 포트(AuthorityRepository)의 쿼리마다 함수 하나다
class JooqAuthorityRepository(private val dslContext: DSLContext) : AuthorityRepository {

    override fun findChain(scope: Scope): ScopeChain? {
        val (head, organizationId) = when (scope.level) {
            ScopeLevel.ORGANIZATION -> emptyList<Scope>() to scope.id

            ScopeLevel.PROGRAM -> {
                val row = dslContext.select(PROGRAMS.ORGANIZATION_ID).from(PROGRAMS)
                    .where(PROGRAMS.ID.eq(scope.id)).fetchOne() ?: return null
                listOf(scope) to row.value1()
            }

            ScopeLevel.ACTIVITY -> {
                val row = dslContext.select(ACTIVITIES.PROGRAM_ID, PROGRAMS.ORGANIZATION_ID)
                    .from(ACTIVITIES).join(PROGRAMS).on(PROGRAMS.ID.eq(ACTIVITIES.PROGRAM_ID))
                    .where(ACTIVITIES.ID.eq(scope.id)).fetchOne() ?: return null
                listOf(scope, Scope.program(row.value1()!!)) to row.value2()
            }
        }
        // 사용자가 연 프로그램(조직 없음, #117)과 그 활동은 사슬이 프로그램에서 끝나고 수집한 범위가 아니다(개설자가 역할을 만들고 준다).
        // 조직이 여는 프로그램은 수집한 범위다(운영자가 관리한다)
        if (organizationId == null) return ScopeChain(head, collected = false)
        val organizations = organizationPath(organizationId) ?: return null
        return ScopeChain(head + organizations.map { Scope.organization(it) }, collected = true)
    }

    override fun isWithdrawn(userId: UserId): Boolean =
        !dslContext.fetchExists(USERS, USERS.ID.eq(userId).and(USERS.DELETED_AT.isNull))

    override fun findGrants(userId: UserId, scopes: Collection<Scope>): List<Grant> =
        dslContext.select().from(ROLE_ASSIGNMENTS).join(ROLES).on(ROLES.ID.eq(ROLE_ASSIGNMENTS.ROLE_ID))
            .where(ROLE_ASSIGNMENTS.USER_ID.eq(userId))
            .and(
                or(
                    ROLE_ASSIGNMENTS.ORGANIZATION_ID.`in`(idsAt(scopes, ScopeLevel.ORGANIZATION)),
                    ROLE_ASSIGNMENTS.PROGRAM_ID.`in`(idsAt(scopes, ScopeLevel.PROGRAM)),
                    ROLE_ASSIGNMENTS.ACTIVITY_ID.`in`(idsAt(scopes, ScopeLevel.ACTIVITY)),
                ),
            )
            .fetch { it.toGrant() }

    override fun findRoles(scopes: List<Scope>): List<Role> {
        val roles = dslContext.selectFrom(ROLES)
            .where(
                or(
                    ROLES.FOUNDER.isTrue,
                    ROLES.ORGANIZATION_ID.`in`(idsAt(scopes, ScopeLevel.ORGANIZATION)),
                    ROLES.PROGRAM_ID.`in`(idsAt(scopes, ScopeLevel.PROGRAM)),
                    ROLES.ACTIVITY_ID.`in`(idsAt(scopes, ScopeLevel.ACTIVITY)),
                ),
            )
            .fetch { it.toRole() }
        // 개설자, 그다음 위쪽 범위의 역할부터(scopes의 뒤쪽이 위쪽이다), 같은 범위 안에서는 이름 순
        return roles.sortedWith(
            compareBy({
                it.scope?.let { scope -> -scopes.indexOf(scope) } ?: Int.MIN_VALUE
            }, { it.name }),
        )
    }

    override fun findRole(id: RoleId): Role? = dslContext.selectFrom(ROLES).where(ROLES.ID.eq(id)).fetchOne()?.toRole()

    override fun findRoleForUpdate(id: RoleId): Role? =
        dslContext.selectFrom(ROLES).where(ROLES.ID.eq(id)).forUpdate().fetchOne()?.toRole()

    override fun createRole(role: Role, at: OffsetDateTime) {
        dslContext.insertInto(ROLES)
            .set(scopeValues(role.scope!!, ROLES.ORGANIZATION_ID, ROLES.PROGRAM_ID, ROLES.ACTIVITY_ID))
            .set(ROLES.ID, role.id)
            .set(ROLES.NAME, role.name)
            .set(ROLES.FOUNDER, false)
            .set(ROLES.PERMISSIONS, role.permissionKeys())
            .set(ROLES.CREATED_AT, at)
            .set(ROLES.UPDATED_AT, at)
            .execute()
    }

    override fun updateRole(role: Role, at: OffsetDateTime) {
        dslContext.update(ROLES)
            .set(ROLES.NAME, role.name)
            .set(ROLES.PERMISSIONS, role.permissionKeys())
            .set(ROLES.UPDATED_AT, at)
            .where(ROLES.ID.eq(role.id))
            .execute()
    }

    override fun deleteRole(id: RoleId) {
        dslContext.deleteFrom(ROLES).where(ROLES.ID.eq(id)).execute()
    }

    override fun countAssignments(roleId: RoleId): Int =
        dslContext.fetchCount(ROLE_ASSIGNMENTS, ROLE_ASSIGNMENTS.ROLE_ID.eq(roleId))

    override fun findAssignments(scope: Scope): List<Grant> =
        dslContext.select().from(ROLE_ASSIGNMENTS).join(ROLES).on(ROLES.ID.eq(ROLE_ASSIGNMENTS.ROLE_ID))
            .where(assignedAt(scope))
            .orderBy(ROLE_ASSIGNMENTS.CREATED_AT, ROLE_ASSIGNMENTS.ID)
            .fetch { it.toGrant() }

    override fun findAssignment(id: GrantId): Grant? =
        dslContext.select().from(ROLE_ASSIGNMENTS).join(ROLES).on(ROLES.ID.eq(ROLE_ASSIGNMENTS.ROLE_ID))
            .where(ROLE_ASSIGNMENTS.ID.eq(id))
            .fetchOne { it.toGrant() }

    override fun createAssignment(grant: Grant, at: OffsetDateTime) {
        try {
            dslContext.insertInto(ROLE_ASSIGNMENTS)
                .set(
                    scopeValues(
                        grant.scope,
                        ROLE_ASSIGNMENTS.ORGANIZATION_ID,
                        ROLE_ASSIGNMENTS.PROGRAM_ID,
                        ROLE_ASSIGNMENTS.ACTIVITY_ID,
                    ),
                )
                .set(ROLE_ASSIGNMENTS.ID, grant.id)
                .set(ROLE_ASSIGNMENTS.USER_ID, grant.userId)
                .set(ROLE_ASSIGNMENTS.ROLE_ID, grant.role.id)
                .set(ROLE_ASSIGNMENTS.CREATED_AT, at)
                .execute()
        } catch (e: DataIntegrityViolationException) {
            throw when (constraintOf(e)) {
                "role_assignments_key" -> ConflictException(
                    "이미 그 역할을 받았습니다",
                    "Already assigned: ${grant.userId} ${grant.role.id} ${grant.scope}",
                    "ALREADY_ASSIGNED",
                )

                "role_assignments_user_id_fkey" ->
                    InvalidInputException("요청 값이 올바르지 않습니다: userId", "User not found: ${grant.userId}", cause = e)

                else -> e
            }
        }
    }

    override fun deleteAssignment(id: GrantId) {
        dslContext.deleteFrom(ROLE_ASSIGNMENTS).where(ROLE_ASSIGNMENTS.ID.eq(id)).execute()
    }

    override fun lockFounders(scope: Scope): List<GrantId> =
        dslContext.select(ROLE_ASSIGNMENTS.ID).from(ROLE_ASSIGNMENTS)
            .join(USERS).on(USERS.ID.eq(ROLE_ASSIGNMENTS.USER_ID))
            .where(ROLE_ASSIGNMENTS.ROLE_ID.eq(Role.FOUNDER_ID)).and(assignedAt(scope))
            .and(USERS.DELETED_AT.isNull)
            .forUpdate().of(ROLE_ASSIGNMENTS)
            .fetch { it.value1()!! }

    // 프로그램: 그 프로그램에 받은 부여, 또는 그 프로그램의 조직이 부여받은 조직이거나 그 아래 조직
    override fun findProgramIdsAllowing(userId: UserId, permission: Permission): List<ProgramId> {
        val (grantedOrganizations, grantedId) = grantedOrganizations(userId, permission)
        return dslContext.withRecursive(grantedOrganizations)
            .select(PROGRAMS.ID).from(PROGRAMS)
            .where(active(userId))
            .and(
                or(
                    PROGRAMS.ORGANIZATION_ID.`in`(select(grantedId).from(grantedOrganizations)),
                    exists(holding(userId, permission).and(ROLE_ASSIGNMENTS.PROGRAM_ID.eq(PROGRAMS.ID))),
                ),
            )
            .fetch { it.value1()!! }
    }

    // 활동: 그 활동이나 그 프로그램에 받은 부여, 또는 그 프로그램의 조직이 부여받은 조직이거나 그 아래 조직
    override fun findActivityIdsAllowing(userId: UserId, permission: Permission): List<ActivityId> {
        val (grantedOrganizations, grantedId) = grantedOrganizations(userId, permission)
        return dslContext.withRecursive(grantedOrganizations)
            .select(ACTIVITIES.ID).from(ACTIVITIES).join(PROGRAMS).on(PROGRAMS.ID.eq(ACTIVITIES.PROGRAM_ID))
            .where(active(userId))
            .and(
                or(
                    PROGRAMS.ORGANIZATION_ID.`in`(select(grantedId).from(grantedOrganizations)),
                    exists(holding(userId, permission).and(ROLE_ASSIGNMENTS.PROGRAM_ID.eq(PROGRAMS.ID))),
                    exists(holding(userId, permission).and(ROLE_ASSIGNMENTS.ACTIVITY_ID.eq(ACTIVITIES.ID))),
                ),
            )
            .fetch { it.value1()!! }
    }

    // userId가 permission을 주는 역할(개설자 포함)을 조직 범위에 받은 조직과 그 아래 조직 전부(재귀 CTE).
    // union은 같은 id를 버리므로 저장된 계층이 어긋나 순환이 있어도 끝난다
    private fun grantedOrganizations(userId: UserId, permission: Permission) = run {
        val granted = name("granted_organizations")
        val grantedId = field(name("granted_organizations", "id"), SQLDataType.UUID)
        val cte = granted.fields("id").`as`(
            select(ROLE_ASSIGNMENTS.ORGANIZATION_ID).from(ROLE_ASSIGNMENTS)
                .join(ROLES).on(ROLES.ID.eq(ROLE_ASSIGNMENTS.ROLE_ID))
                .where(grants(userId, permission)).and(ROLE_ASSIGNMENTS.ORGANIZATION_ID.isNotNull)
                .union(
                    select(ORGANIZATIONS.ID).from(ORGANIZATIONS)
                        .join(table(granted)).on(ORGANIZATIONS.PARENT_ID.eq(grantedId)),
                ),
        )
        cte to grantedId
    }

    // userId가 permission을 주는 역할을 받은 부여(범위 조건은 부르는 쪽이 더한다)
    private fun holding(userId: UserId, permission: Permission) = selectOne().from(ROLE_ASSIGNMENTS)
        .join(ROLES).on(ROLES.ID.eq(ROLE_ASSIGNMENTS.ROLE_ID))
        .where(grants(userId, permission))

    private fun grants(userId: UserId, permission: Permission): Condition = ROLE_ASSIGNMENTS.USER_ID.eq(userId)
        .and(ROLES.FOUNDER.isTrue.or(condition("{0} = any({1})", `val`(permission.key), ROLES.PERMISSIONS)))

    private fun active(userId: UserId): Condition =
        exists(selectOne().from(USERS).where(USERS.ID.eq(userId)).and(USERS.DELETED_AT.isNull))

    // organizationId부터 위로 올라간 조직 id(자기 자신이 첫 항목). 없는 조직이면 null
    private fun organizationPath(organizationId: OrganizationId): List<OrganizationId>? {
        val upward = name("upward")
        val upwardId = field(name("upward", "id"), SQLDataType.UUID)
        val ancestry = upward.fields("id").`as`(
            select(ORGANIZATIONS.ID).from(ORGANIZATIONS).where(ORGANIZATIONS.ID.eq(organizationId))
                .union(
                    select(ORGANIZATIONS.PARENT_ID).from(ORGANIZATIONS)
                        .join(table(upward)).on(ORGANIZATIONS.ID.eq(upwardId))
                        .where(ORGANIZATIONS.PARENT_ID.isNotNull),
                ),
        )
        val parents = dslContext.withRecursive(ancestry)
            .select(ORGANIZATIONS.ID, ORGANIZATIONS.PARENT_ID).from(ORGANIZATIONS)
            .where(ORGANIZATIONS.ID.`in`(select(upwardId).from(ancestry)))
            .fetchMap(ORGANIZATIONS.ID, ORGANIZATIONS.PARENT_ID)
        if (organizationId !in parents) return null
        return generateSequence(organizationId) { parents[it] }.take(parents.size).toList()
    }

    private fun assignedAt(scope: Scope): Condition = when (scope.level) {
        ScopeLevel.ORGANIZATION -> ROLE_ASSIGNMENTS.ORGANIZATION_ID.eq(scope.id)
        ScopeLevel.PROGRAM -> ROLE_ASSIGNMENTS.PROGRAM_ID.eq(scope.id)
        ScopeLevel.ACTIVITY -> ROLE_ASSIGNMENTS.ACTIVITY_ID.eq(scope.id)
    }

    private fun idsAt(scopes: Collection<Scope>, level: ScopeLevel) = scopes.filter { it.level == level }.map { it.id }

    private fun scopeValues(
        scope: Scope,
        organizationId: Field<UUID?>,
        programId: Field<UUID?>,
        activityId: Field<UUID?>,
    ): Map<Field<*>, Any?> = mapOf(
        organizationId to scope.id.takeIf { scope.level == ScopeLevel.ORGANIZATION },
        programId to scope.id.takeIf { scope.level == ScopeLevel.PROGRAM },
        activityId to scope.id.takeIf { scope.level == ScopeLevel.ACTIVITY },
    )

    private fun Role.permissionKeys(): Array<String?> = permissions.map { it.key }.sorted().toTypedArray()

    private fun Record.toRole() = Role(
        id = get(ROLES.ID)!!,
        scope = scopeOf(get(ROLES.ORGANIZATION_ID), get(ROLES.PROGRAM_ID), get(ROLES.ACTIVITY_ID)),
        name = get(ROLES.NAME)!!,
        founder = get(ROLES.FOUNDER)!!,
        // 모르는 키는 DB check가 막는다. 권한을 목록에서 뺄 때는 행부터 정리한다
        permissions = get(ROLES.PERMISSIONS)!!.mapNotNull { key -> key?.let { Permission.ofKey(it) } }.toSet(),
    )

    private fun Record.toGrant() = Grant(
        id = get(ROLE_ASSIGNMENTS.ID)!!,
        userId = get(ROLE_ASSIGNMENTS.USER_ID)!!,
        role = toRole(),
        scope = scopeOf(
            get(ROLE_ASSIGNMENTS.ORGANIZATION_ID),
            get(ROLE_ASSIGNMENTS.PROGRAM_ID),
            get(ROLE_ASSIGNMENTS.ACTIVITY_ID),
        )!!,
    )

    private fun scopeOf(organizationId: UUID?, programId: UUID?, activityId: UUID?): Scope? = when {
        organizationId != null -> Scope.organization(organizationId)
        programId != null -> Scope.program(programId)
        activityId != null -> Scope.activity(activityId)
        else -> null
    }
}
