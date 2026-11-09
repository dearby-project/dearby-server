package io.wid.dearby.adaptor.web.v1.identities

import io.wid.dearby.adaptor.identity.apple.AppleIdTokenCredential
import io.wid.dearby.adaptor.identity.apple.AppleWebCredential
import io.wid.dearby.adaptor.identity.discord.DiscordCredential
import io.wid.dearby.adaptor.identity.google.GoogleCredential
import io.wid.dearby.adaptor.web.userId
import io.wid.dearby.application.auth.AuthService
import io.wid.dearby.application.user.StoredIdentity
import io.wid.dearby.application.user.UserService
import io.wid.dearby.domain.user.IdentityProvider
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime

// 설정 화면 "연결된 로그인"(docs/api/auth.md "내 계정"): 연결된 외부 계정 목록·연결·해제. 로그인 필요(@RolesAllowed USER).
// 연결 본문은 그 제공자의 로그인 본문과 같고 같은 확인을 거친다(제공자별 엔드포인트, 모두 같은 AuthService.link). 성공 204,
// 다른 Dearby 계정에 연결된 외부 계정 409 IDENTITY_ALREADY_LINKED, 이 계정에 같은 제공자의 다른 계정이 이미 있으면 409 PROVIDER_ALREADY_LINKED.
// 주소는 /v1/identities 아래다(내 목록은 /me). 애플 웹 방식 연결만 로그인 주소를 정할 때까지 옛 주소(/v1/me/identities/…)에 두어
// 클래스 경로를 /v1로 두고 메서드마다 전체 경로를 적는다
@RestController
@RequestMapping("/v1")
class IdentityController(private val userService: UserService, private val authService: AuthService) {

    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/identities/me")
    fun list(@AuthenticationPrincipal jwt: Jwt) =
        IdentityListResponse(userService.identities(jwt.userId()).map(IdentityResponse::from))

    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/identities/google")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun google(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody credential: GoogleCredential) =
        authService.link(jwt.userId(), credential)

    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/identities/apple")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun apple(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody credential: AppleIdTokenCredential) =
        authService.link(jwt.userId(), credential)

    // 애플 웹 방식(Android): /v1/auth/apple/web/start·callback을 거쳐 앱 주소로 돌아온 code와 verifier. 로그인 주소 결정 대기라 옛 주소 그대로
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/me/identities/apple/web/exchange")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun appleWeb(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody credential: AppleWebCredential) =
        authService.link(jwt.userId(), credential)

    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/identities/discord")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun discord(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody credential: DiscordCredential) =
        authService.link(jwt.userId(), credential)

    // 마지막 로그인 수단이면 409 LAST_SIGN_IN_METHOD. 모르는 제공자 이름 400, 연결 안 됨 404
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/identities/{provider}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun unlink(@AuthenticationPrincipal jwt: Jwt, @PathVariable("provider") provider: IdentityProvider) =
        authService.unlink(jwt.userId(), provider)
}

data class IdentityListResponse(val items: List<IdentityResponse>)

// provider는 소문자(apple·google·discord). email은 애플이 준 가린 이메일 그대로일 수 있다. avatarUrl은 구글 사진·디스코드 아바타(애플은 null)
data class IdentityResponse(
    val provider: String,
    val email: String?,
    val displayName: String?,
    val avatarUrl: String?,
    val linkedAt: OffsetDateTime,
) {
    companion object {
        fun from(identity: StoredIdentity) = IdentityResponse(
            identity.provider.apiName,
            identity.email,
            identity.displayName,
            identity.avatarUrl,
            identity.linkedAt,
        )
    }
}
