package io.wid.dearby.adaptor.web.v1.me

import io.wid.dearby.application.auth.AuthService
import io.wid.dearby.application.user.UserService
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.IdentityProvider
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.UUID

// 로그인한 사용자 자신의 계정(docs/api/auth.md "내 계정"). 로그인 필요(@RolesAllowed USER)
@RestController
@RequestMapping("/v1/me")
class AccountController(private val userService: UserService, private val authService: AuthService) {

    // 가입일과 연결된 로그인 수단. 토큰은 맞지만 계정이 지워졌으면 401
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping
    fun me(@AuthenticationPrincipal jwt: Jwt): MeResponse {
        val userId = jwt.userId()
        val summary = userService.summary(userId)
        return MeResponse(
            userId,
            summary.createdAt,
            SignInMethodsResponse(
                apple = IdentityProvider.APPLE in summary.providers,
                google = IdentityProvider.GOOGLE in summary.providers,
                discord = IdentityProvider.DISCORD in summary.providers,
            ),
        )
    }

    // 되돌릴 수 없다. 앱은 확인을 받은 뒤 부르고, 성공하면 저장한 토큰을 지운다. 이미 지운 계정이어도 204
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@AuthenticationPrincipal jwt: Jwt) = authService.deleteAccount(jwt.userId())
}

data class MeResponse(val id: UUID, val createdAt: OffsetDateTime, val signInMethods: SignInMethodsResponse)

data class SignInMethodsResponse(val apple: Boolean, val google: Boolean, val discord: Boolean)

// access token의 sub = 사용자 id(JwtTokenService)
internal fun Jwt.userId(): UserId = UUID.fromString(subject)
