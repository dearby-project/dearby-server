package io.wid.dearby.adaptor.web.v1.organization

import io.wid.dearby.application.follow.FollowService
import io.wid.dearby.application.organization.OrganizationListFilter
import io.wid.dearby.application.organization.OrganizationService
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.organization.OrganizationKind
import io.wid.dearby.domain.organization.SchoolCategory
import io.wid.dearby.domain.region.Regions
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 조직(docs/api/organization.md). 조회는 토큰 없이(@PermitAll), 만들기·지우기는 관리자만(@RolesAllowed ADMIN),
// 고치기는 관리자나 organization.edit 권한이 있는 사용자(#136, AuthorityService가 판정한다).
// 관리자 역할은 DB에서 직접 준다(user_roles). 형식이 틀린 본문은 인가보다 먼저 400이다(@Valid가 핸들러 호출 전에 돈다).
// 만들기·고치기는 로그인한 관리자를 받는다: 로고 업로드 id(#130)는 그 사용자가 올린 것이어야 붙는다.
// 미확인 조직(#139)은 공개 조회에 나오지 않는다. 운영자만 목록(verified=false)과 상세로 보고, 확인(PATCH)·합치기(DELETE ?mergeInto=)를 한다
@RestController
@RequestMapping("/v1/organizations")
class OrganizationController(
    private val organizationService: OrganizationService,
    private val followService: FollowService,
) {

    // 확인된 조직의 이름 순 목록. page는 0부터, size는 1~100(기본 20). 범위 밖이면 400.
    // verified=false는 미확인 조직의 목록이고 관리자만 본다(토큰이 없으면 401, ADMIN이 없으면 403).
    // q는 이름 검색(#176): 이름에 그 글자가 든 조직만, 그 글자로 시작하는 이름이 앞이다. 100자를 넘으면 400.
    // kind · schoolCategory(여럿은 쉼표, 빈 값은 없는 것으로 본다)와 topLevel(true면 상위 조직이 없는 조직만)로 좁힌다(#210). 모르는 값은 400.
    // region은 응답 region의 글자("충북" · "충북 청주시", #228)로 그 지역만 준다. 낱말이 셋 이상이거나 모르는 시도면 400
    @PermitAll
    @GetMapping
    @Suppress("LongParameterList") // 요청 칸마다 하나다
    fun list(
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
        @RequestParam("verified", defaultValue = "true") verified: Boolean,
        @RequestParam("q", required = false) query: String?,
        @RequestParam("kind", required = false) kind: List<OrganizationKind?>?,
        @RequestParam("schoolCategory", required = false) schoolCategory: List<SchoolCategory?>?,
        @RequestParam("topLevel", defaultValue = "false") topLevel: Boolean,
        @RequestParam("region", required = false) region: String?,
        user: User?,
    ): OrganizationListResponse {
        if (!verified) requireAdmin(user)
        val filter = OrganizationListFilter(
            verified = verified,
            query = query,
            kinds = kind.orEmpty().filterNotNull().toSet(),
            schoolCategories = schoolCategory.orEmpty().filterNotNull().toSet(),
            topLevel = topLevel,
            region = region?.takeIf { it.isNotBlank() }?.let {
                Regions.parse(it) ?: throw InvalidInputException("요청 값이 올바르지 않습니다: region")
            },
        )
        return OrganizationListResponse.from(organizationService.list(page, size, filter))
    }

    // 없으면 404, id가 UUID 모양이 아니면 400. 미확인 조직은 관리자에게만 보이고 다른 사람에게는 없는 조직처럼 404다.
    // 조직 페이지라 팔로워 수와 내가 팔로우했는지(비로그인이면 null)를 붙인다(docs/api/follow.md)
    @PermitAll
    @GetMapping("/{id}")
    fun get(@PathVariable("id") id: UUID, user: User?): OrganizationPageResponse {
        val organization = OrganizationResponse.from(organizationService.get(id, includeUnverified = user.isAdmin()))
        val follow = followService.organizationState(id, user?.id)
        return OrganizationPageResponse(organization, follow.followerCount, follow.following)
    }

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

    // 전체 바꾸기. 만들기의 오류에 더해 없는 조직 404, 자기 자신이나 하위 조직을 상위로 고르면 400.
    // 운영자이거나 그 조직에서 organization.edit이 있어야 한다(#136, 없으면 403). 상위 조직 바꾸기는 운영자만
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/{id}")
    fun update(@PathVariable("id") id: UUID, @Valid @RequestBody request: OrganizationRequest, user: User) =
        OrganizationResponse.from(organizationService.update(user, id, request.toDraft()))

    // 확인하기(#139): {"verified": true}만 받는다(확인을 되돌리지 않는다). 없는 조직 404
    @RolesAllowed(UserRole.Name.ADMIN)
    @PatchMapping("/{id}")
    fun verify(@PathVariable("id") id: UUID, @RequestBody request: OrganizationVerifyRequest): OrganizationResponse {
        if (!request.verified) throw InvalidInputException("확인은 되돌릴 수 없습니다: verified")
        return OrganizationResponse.from(organizationService.verify(id))
    }

    // 없는 조직 404, 하위 조직이 있으면 409 HAS_CHILDREN, 프로그램이 있으면 409 HAS_PROGRAMS, 현직업으로 고른 사람이 있으면
    // 409 HAS_CURRENT_JOBS. mergeInto가 있으면 미확인 조직을 그 조직에 합치며 지운다(#139: 없는 대상·확인된 원본·같은 조직은 400)
    @RolesAllowed(UserRole.Name.ADMIN)
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable("id") id: UUID, @RequestParam("mergeInto", required = false) mergeInto: UUID?) {
        if (mergeInto == null) organizationService.delete(id) else organizationService.merge(id, mergeInto)
    }

    private fun User?.isAdmin() = this != null && UserRole.ADMIN in roles

    private fun requireAdmin(user: User?) {
        if (user == null) throw AuthenticationFailedException("로그인이 필요합니다", "Unverified organizations without token")
        if (!user.isAdmin()) throw ForbiddenException("운영자만 볼 수 있습니다", "Unverified organizations by ${user.id}")
    }
}
