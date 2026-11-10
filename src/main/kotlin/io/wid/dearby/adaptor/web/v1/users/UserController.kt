package io.wid.dearby.adaptor.web.v1.users

import io.wid.dearby.application.auth.AuthService
import io.wid.dearby.application.profile.SocialLinkService
import io.wid.dearby.application.user.UserService
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

// 로그인한 사용자 자신(docs/api/auth.md "내 계정"). 자기 자신은 /users/me로 가리키고 토큰의 사용자로 찾는다.
// 계정 자원은 따로 두지 않는다(2026-11-09 사용자 결정): 간편 로그인만 쓰므로 id·역할이면 충분하다.
@RestController
@RequestMapping("/v1/users")
class UserController(
    private val userService: UserService,
    private val authService: AuthService,
    private val socialLinkService: SocialLinkService,
) {

    // DB에서 읽은 id·역할. 토큰은 맞지만 탈퇴했거나 지워진 계정이면 401
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/me")
    fun me(user: User) = MeResponse.from(userService.get(user.id))

    // 탈퇴(#71). 되돌릴 수 없다: 로그인 연결이 모두 끊겨 같은 외부 계정으로 다시 로그인하면 새 계정이다.
    // 앱은 확인을 받은 뒤 부르고, 성공하면 저장한 토큰을 지운다. 이미 탈퇴했거나 없는 계정이어도 204.
    // 저장소 가져오기에서 쥔 GitHub 토큰이 있으면 함께 폐기한다(#84). auth는 profile을 참조하지 않아 여기서 따로 부른다
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(user: User) {
        authService.withdraw(user.id)
        socialLinkService.revokeHeldGitHubToken(user.id)
    }
}

// id는 토큰의 sub와 같은 사용자 id, roles는 지금 DB에 있는 역할
data class MeResponse(val id: UserId, val roles: List<UserRole>) {
    companion object {
        fun from(user: User) = MeResponse(user.id, user.roles)
    }
}
