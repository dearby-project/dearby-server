package io.wid.dearby.adaptor.web.v1.follows

import io.wid.dearby.adaptor.web.v1.organization.OrganizationSummaryResponse
import io.wid.dearby.adaptor.web.v1.programs.ProgramResponse
import io.wid.dearby.application.follow.FollowService
import io.wid.dearby.application.follow.FollowState
import io.wid.dearby.application.follow.MyFollows
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.UUID

// 조직 · 시리즈 팔로우(docs/api/follow.md). 조직 · 프로그램 id로 가리키는 내 팔로우다(README "주소": 다른 자원의 id로 가리키는 자기 자원,
// "열리면 알림"과 같은 모양). 로그인 필요. 팔로워 수와 내가 팔로우했는지는 조직 · 프로그램 한 건 응답에도 붙는다
@RestController
@RequestMapping("/v1")
class FollowController(private val followService: FollowService) {

    // 팔로우한다. 200(이미 했어도)과 바뀐 수. 없는 · 미확인 조직 404
    @RolesAllowed(UserRole.Name.USER)
    @PutMapping("/organization-follows/{organizationId}")
    fun followOrganization(@PathVariable organizationId: UUID, user: User) =
        FollowStateResponse.from(followService.followOrganization(user, organizationId))

    // 푼다. 하지 않았어도 204
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/organization-follows/{organizationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun unfollowOrganization(@PathVariable organizationId: UUID, user: User) =
        followService.unfollowOrganization(user.id, organizationId)

    // 시리즈(프로그램)를 팔로우한다. 없거나 그 회원에게 열리지 않는 프로그램 404
    @RolesAllowed(UserRole.Name.USER)
    @PutMapping("/program-follows/{programId}")
    fun followProgram(@PathVariable programId: UUID, user: User) =
        FollowStateResponse.from(followService.followProgram(user, programId))

    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/program-follows/{programId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun unfollowProgram(@PathVariable programId: UUID, user: User) = followService.unfollowProgram(user.id, programId)

    // 내가 팔로우한 조직 · 시리즈(각각 최근 순, 쪽 없이 전부)
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/follows/me")
    fun mine(user: User) = MyFollowsResponse.from(followService.mine(user))
}

data class FollowStateResponse(val followerCount: Int, val following: Boolean?) {
    companion object {
        fun from(state: FollowState) = FollowStateResponse(state.followerCount, state.following)
    }
}

data class FollowedOrganizationResponse(val organization: OrganizationSummaryResponse, val followedAt: OffsetDateTime)

data class FollowedProgramResponse(val program: ProgramResponse, val followedAt: OffsetDateTime)

data class MyFollowsResponse(
    val organizations: List<FollowedOrganizationResponse>,
    val programs: List<FollowedProgramResponse>,
) {
    companion object {
        fun from(follows: MyFollows) = MyFollowsResponse(
            follows.organizations.map {
                FollowedOrganizationResponse(
                    OrganizationSummaryResponse.from(it.organization.organization),
                    it.followedAt,
                )
            },
            follows.programs.map { FollowedProgramResponse(ProgramResponse.from(it.program), it.followedAt) },
        )
    }
}
