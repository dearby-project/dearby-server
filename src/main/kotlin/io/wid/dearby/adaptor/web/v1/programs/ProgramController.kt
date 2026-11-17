package io.wid.dearby.adaptor.web.v1.programs

import io.wid.dearby.application.follow.FollowService
import io.wid.dearby.application.program.ProgramHostType
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ForbiddenException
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

// 프로그램(docs/api/program.md). 조회는 토큰 없이(@PermitAll), 만들기·고치기·지우기는 관리자나 권한이 있는 사용자(#136,
// AuthorityService가 판정한다).
// 관리자 역할은 DB에서 직접 준다(user_roles). 형식이 틀린 본문은 인가보다 먼저 400이다(@Valid가 핸들러 호출 전에 돈다).
// 조직별 목록은 조직 주소 아래에 두지만(README "주소") program이 organization을 참조하는 방향이라 이 컨트롤러가 받는다.
// 만들기·고치기는 로그인한 관리자를 받는다: 커버·로고 업로드 id(#130)는 그 사용자가 올린 것이어야 붙는다
@RestController
@RequestMapping("/v1")
class ProgramController(private val programService: ProgramService, private val followService: FollowService) {

    // 이름 순 목록. page는 0부터, size는 1~100(기본 20). 범위 밖이면 400.
    // 운영자용 조건(#182) includeHidden · includeLinkOnly · host(ORGANIZATION | USER)는 하나라도 보내면 운영자만 쓴다
    // (토큰이 없으면 401, ADMIN이 없으면 403. 값이 기본값과 같아도 마찬가지). 안 보내면 지금과 같은 공개 목록이다
    @PermitAll
    @GetMapping("/programs")
    fun list(
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
        @RequestParam("includeHidden", required = false) includeHidden: Boolean?,
        @RequestParam("includeLinkOnly", required = false) includeLinkOnly: Boolean?,
        @RequestParam("host", required = false) host: ProgramHostType?,
        @RequestParam("q", required = false) query: String?,
        user: User?,
    ): ProgramListResponse {
        // 이름 검색(q)만 보내면 누구나 쓴다(docs/api/discover.md "검색"): 공개 목록을 프로그램 이름으로 거른다
        if (listOf(includeHidden, includeLinkOnly, host).all { it == null }) {
            val filter = programService.adminFilter(
                includeHidden = false,
                includeLinkOnly = false,
                host = null,
                query = query,
            )
            return ProgramListResponse.from(programService.list(page, size, filter))
        }
        if (user == null) throw AuthenticationFailedException("로그인이 필요합니다", "Admin program list without token")
        if (UserRole.ADMIN !in user.roles) {
            throw ForbiddenException("운영자만 쓸 수 있는 조건입니다", "Admin program list by ${user.id}")
        }
        val filter = programService.adminFilter(includeHidden ?: false, includeLinkOnly ?: false, host, query)
        return ProgramListResponse.from(programService.list(page, size, filter))
    }

    // 없으면 404, id가 UUID 모양이 아니면 400
    // 숨긴 프로그램과 연 사람이 탈퇴한 프로그램은 404(#117). 운영자 토큰이면 보인다.
    // 시리즈 페이지라 팔로워 수와 내가 팔로우했는지(비로그인이면 null)를 붙인다(docs/api/follow.md)
    @PermitAll
    @GetMapping("/programs/{id}")
    fun get(@PathVariable("id") id: UUID, user: User?): ProgramPageResponse {
        val program = ProgramResponse.from(programService.get(id, user))
        val follow = followService.programState(id, user?.id)
        return ProgramPageResponse(program, follow.followerCount, follow.following)
    }

    // 운영자의 숨기기 · 숨김 풀기(#117). 200과 프로그램. 없는 프로그램 404
    @RolesAllowed(UserRole.Name.ADMIN)
    @PutMapping("/programs/{id}/hidden")
    fun hide(@PathVariable("id") id: UUID) = ProgramResponse.from(programService.setHidden(id, hidden = true))

    @RolesAllowed(UserRole.Name.ADMIN)
    @DeleteMapping("/programs/{id}/hidden")
    fun unhide(@PathVariable("id") id: UUID) = ProgramResponse.from(programService.setHidden(id, hidden = false))

    // 내가 운영하는 프로그램(#117 개설자 보기): 받은 역할로 program.edit을 가진 프로그램 전부, 이름 순. 운영자도 자기 부여만 나온다
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @GetMapping("/my-programs")
    fun mine(user: User) = ProgramListResponse.from(programService.mine(user))

    // 그 조직에 바로 딸린 프로그램의 최근 활동 순 목록(하위 조직의 프로그램은 빼고)과 활동 개수 합. page·size는 목록과 같다.
    // 없는 조직 404
    @PermitAll
    @GetMapping("/organizations/{id}/programs")
    fun listByOrganization(
        @PathVariable("id") organizationId: UUID,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
    ) = ProgramGroupListResponse.from(programService.listByOrganization(organizationId, page, size))

    // 201과 만든 프로그램. 없는 조직·태그 400, 그 조직에 같은 이름의 프로그램이 있으면 409 PROGRAM_NAME_TAKEN
    // 운영자이거나 그 조직에서 program.create가 있어야 한다(#136, 없으면 403). 운영자가 아닌 사람은 개설자 역할을 받는다
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PostMapping("/programs")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@Valid @RequestBody request: ProgramRequest, user: User) =
        ProgramResponse.from(programService.create(user, request.toDraft()))

    // 전체 바꾸기. 만들기의 오류에 더해 없는 프로그램 404. 운영자이거나 program.edit이 있어야 하고(#136) 조직 옮기기는 운영자만
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/programs/{id}")
    fun update(@PathVariable("id") id: UUID, @Valid @RequestBody request: ProgramRequest, user: User) =
        ProgramResponse.from(programService.update(user, id, request.toDraft()))

    // 없는 프로그램 404, 활동이 있는 프로그램 409 HAS_ACTIVITIES. 운영자나 개설자만(#136)
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @DeleteMapping("/programs/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable("id") id: UUID, user: User) = programService.delete(user, id)
}
