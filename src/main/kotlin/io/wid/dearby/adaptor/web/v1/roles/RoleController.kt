package io.wid.dearby.adaptor.web.v1.roles

import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.authority.MyPermissions
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.authority.Grant
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Role
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.authority.ScopeLevel
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 역할 · 역할 부여와 내 권한(docs/api/role.md, #136). 모두 로그인 필요. 범위는 주소의 조직 · 프로그램 · 활동이고
// 판정은 AuthorityService가 한다(운영자는 전부, 그 밖은 범위에서 받은 권한). 역할 관리 화면은 시안이 나온 뒤라 최소만 둔다
@RestController
@RequestMapping("/v1")
@RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
@Suppress("TooManyFunctions") // 경로 하나에 함수 하나다
class RoleController(private val authorityService: AuthorityService) {

    // 그 범위에서 내가 가진 권한과 개설자인지. 없는 범위 404
    @GetMapping("/{scopes:organizations|programs|activities}/{id}/my-permissions")
    fun myPermissions(@PathVariable scopes: String, @PathVariable id: UUID, user: User) =
        MyPermissionsResponse.from(authorityService.myPermissions(user, scopeOf(scopes, id)))

    // 그 범위에서 보이는 역할(개설자, 위쪽 범위의 역할, 이 범위의 역할). role.manage나 role.assign이 없으면 403
    @GetMapping("/{scopes:organizations|programs|activities}/{id}/roles")
    fun roles(@PathVariable scopes: String, @PathVariable id: UUID, user: User) =
        RoleListResponse(authorityService.roles(user, scopeOf(scopes, id)).map { RoleResponse.from(it) })

    // 201과 만든 역할. role.manage가 없거나 자기 권한을 넘는 권한이면 403, 같은 이름 409 ROLE_NAME_TAKEN
    @PostMapping("/{scopes:organizations|programs|activities}/{id}/roles")
    @ResponseStatus(HttpStatus.CREATED)
    fun createRole(
        @PathVariable scopes: String,
        @PathVariable id: UUID,
        @Valid @RequestBody request: RoleRequest,
        user: User,
    ) = RoleResponse.from(
        authorityService.createRole(user, scopeOf(scopes, id), request.name, request.permissionSet()),
    )

    // 이름과 권한을 모두 바꾼다. 개설자 역할 409 FOUNDER_ROLE
    @PutMapping("/roles/{id}")
    fun updateRole(@PathVariable id: UUID, @Valid @RequestBody request: RoleRequest, user: User) =
        RoleResponse.from(authorityService.updateRole(user, id, request.name, request.permissionSet()))

    // 부여된 사람이 있으면 409 ROLE_IN_USE, 개설자 역할 409 FOUNDER_ROLE
    @DeleteMapping("/roles/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteRole(@PathVariable id: UUID, user: User) = authorityService.deleteRole(user, id)

    // 그 범위에 바로 한 부여. role.manage나 role.assign이 없으면 403
    @GetMapping("/{scopes:organizations|programs|activities}/{id}/role-assignments")
    fun assignments(@PathVariable scopes: String, @PathVariable id: UUID, user: User) = RoleAssignmentListResponse(
        authorityService.assignments(user, scopeOf(scopes, id)).map { RoleAssignmentResponse.from(it) },
    )

    // 201과 부여. 다른 계층의 역할 · 없는 사용자 400, role.assign이 없거나 자기 권한을 넘는 역할이면 403, 이미 받음 409
    @PostMapping("/{scopes:organizations|programs|activities}/{id}/role-assignments")
    @ResponseStatus(HttpStatus.CREATED)
    fun assign(
        @PathVariable scopes: String,
        @PathVariable id: UUID,
        @RequestBody request: RoleAssignmentRequest,
        user: User,
    ) = RoleAssignmentResponse.from(authorityService.assign(user, scopeOf(scopes, id), request.userId, request.roleId))

    // 없는 부여 404, 마지막 개설자 409 LAST_FOUNDER
    @DeleteMapping("/role-assignments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revoke(@PathVariable id: UUID, user: User) = authorityService.revoke(user, id)

    private fun scopeOf(scopes: String, id: UUID) = when (scopes) {
        "organizations" -> Scope.organization(id)
        "programs" -> Scope.program(id)
        else -> Scope.activity(id)
    }
}

// 역할 만들기 · 고치기 본문. permissions는 권한 키 목록(빼면 빈 목록, 겹치면 하나로). 모르는 키는 400
data class RoleRequest(
    @field:NotBlank @field:Size(max = Role.NAME_MAX_LENGTH) val name: String,
    val permissions: List<String> = emptyList(),
) {
    fun permissionSet(): Set<Permission> = permissions.map {
        Permission.ofKey(it) ?: throw InvalidInputException("요청 값이 올바르지 않습니다: permissions")
    }.toSet()
}

data class RoleAssignmentRequest(val userId: UUID, val roleId: UUID)

// 범위: type은 ORGANIZATION · PROGRAM · ACTIVITY
data class ScopeResponse(val type: ScopeLevel, val id: UUID) {
    companion object {
        fun from(scope: Scope) = ScopeResponse(scope.level, scope.id)
    }
}

// permissions는 권한 키를 권한 목록 순서로. 개설자는 전체 목록이고 scope는 null이다
data class RoleResponse(
    val id: UUID,
    val name: String,
    val founder: Boolean,
    val permissions: List<String>,
    val scope: ScopeResponse?,
) {
    companion object {
        fun from(role: Role) = RoleResponse(
            id = role.id,
            name = role.name,
            founder = role.founder,
            permissions = keys(role.granted),
            scope = role.scope?.let { ScopeResponse.from(it) },
        )
    }
}

data class RoleListResponse(val items: List<RoleResponse>)

data class RoleAssignmentResponse(val id: UUID, val userId: UUID, val role: RoleResponse, val scope: ScopeResponse) {
    companion object {
        fun from(grant: Grant) = RoleAssignmentResponse(
            grant.id,
            grant.userId,
            RoleResponse.from(grant.role),
            ScopeResponse.from(grant.scope),
        )
    }
}

data class RoleAssignmentListResponse(val items: List<RoleAssignmentResponse>)

data class MyPermissionsResponse(val permissions: List<String>, val founder: Boolean) {
    companion object {
        fun from(myPermissions: MyPermissions) =
            MyPermissionsResponse(keys(myPermissions.permissions), myPermissions.founder)
    }
}

private fun keys(permissions: Set<Permission>) = Permission.entries.filter { it in permissions }.map { it.key }
