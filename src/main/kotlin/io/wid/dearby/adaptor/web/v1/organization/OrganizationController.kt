package io.wid.dearby.adaptor.web.v1.organization

import io.wid.dearby.application.organization.OrganizationService
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 조직(docs/api/organization.md). 조회는 토큰 없이(@PermitAll), 만들기·고치기·지우기는 관리자만(@RolesAllowed ADMIN).
// 관리자 역할은 DB에서 직접 준다(user_roles). 형식이 틀린 본문은 인가보다 먼저 400이다(@Valid가 핸들러 호출 전에 돈다).
// 만들기·고치기는 로그인한 관리자를 받는다: 로고 업로드 id(#130)는 그 사용자가 올린 것이어야 붙는다
@RestController
@RequestMapping("/v1/organizations")
class OrganizationController(private val organizationService: OrganizationService) {

    // 이름 순 목록. page는 0부터, size는 1~100(기본 20). 범위 밖이면 400
    @PermitAll
    @GetMapping
    fun list(
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
    ) = OrganizationListResponse.from(organizationService.list(page, size))

    // 없으면 404, id가 UUID 모양이 아니면 400
    @PermitAll
    @GetMapping("/{id}")
    fun get(@PathVariable("id") id: UUID) = OrganizationResponse.from(organizationService.get(id))

    // 바로 아래 하위 조직의 이름 순 목록. page·size는 목록과 같다. 없는 조직 404, id가 UUID 모양이 아니면 400
    @PermitAll
    @GetMapping("/{id}/children")
    fun children(
        @PathVariable("id") id: UUID,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
    ) = OrganizationListResponse.from(organizationService.children(id, page, size))

    // 201과 만든 조직. 없는 상위 조직 400, 로고 업로드를 찾지 못하거나 맞지 않으면 400 UPLOAD_NOT_FOUND·UPLOAD_MISMATCH
    @RolesAllowed(UserRole.Name.ADMIN)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@Valid @RequestBody request: OrganizationRequest, user: User) =
        OrganizationResponse.from(organizationService.create(user.id, request.toDraft()))

    // 전체 바꾸기. 만들기의 오류에 더해 없는 조직 404, 자기 자신이나 하위 조직을 상위로 고르면 400
    @RolesAllowed(UserRole.Name.ADMIN)
    @PutMapping("/{id}")
    fun update(@PathVariable("id") id: UUID, @Valid @RequestBody request: OrganizationRequest, user: User) =
        OrganizationResponse.from(organizationService.update(user.id, id, request.toDraft()))

    // 없는 조직 404, 하위 조직이 있으면 409 HAS_CHILDREN
    @RolesAllowed(UserRole.Name.ADMIN)
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable("id") id: UUID) = organizationService.delete(id)
}
