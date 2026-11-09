package io.wid.dearby.adaptor.web.v1.users

import io.wid.dearby.application.auth.AuthService
import io.wid.dearby.application.user.UserService
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertFalse
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 로그인한 사용자 자신(docs/api/auth.md "내 계정"). 자기 자신은 /users/me로 가리키고 토큰의 사용자로 찾는다.
// 계정 자원은 따로 두지 않는다(2026-11-09 사용자 결정): 간편 로그인만 쓰므로 id·역할이면 충분하다.
// 보기·탈퇴는 USER, 복구는 탈퇴한 계정(DELETED)만 한다(#22)
@RestController
@RequestMapping("/v1/users")
class UserController(private val userService: UserService, private val authService: AuthService) {

    // DB에서 읽은 id·역할. 토큰은 맞지만 계정이 지워졌으면 401
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/me")
    fun me(user: User) = MeResponse.from(userService.get(user.id))

    // 탈퇴. 30일 동안은 같은 계정으로 로그인해 복구할 수 있다(그 사이 로그인하면 역할이 DELETED뿐이다).
    // 앱은 확인을 받은 뒤 부르고, 성공하면 저장한 토큰을 지운다. 이미 탈퇴했거나 없는 계정이어도 204
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(user: User) = authService.withdraw(user.id)

    // 복구(#22): {"deleted": false}만 받는다. 200과 복구한 계정(역할은 원래대로). 토큰의 역할은 그대로라 앱은 이어서 refresh로 새 토큰을 받는다.
    // 이미 복구했으면 그대로 200. 복구 기간(30일)이 지났으면 409 RESTORE_PERIOD_EXPIRED, 연결이 하나도 남지 않았으면 409 NO_SIGN_IN_METHOD
    @RolesAllowed(UserRole.Name.DELETED)
    @PatchMapping("/me")
    fun restore(@Suppress("UnusedParameter") @Valid @RequestBody request: UserPatchRequest, user: User) =
        MeResponse.from(userService.restore(user.id, OffsetDateTime.now(ZoneOffset.UTC)))
}

// 계정 고치기 본문: 지금은 탈퇴 표시를 거두는 것(deleted false)만 있다. 빠지거나 true면 400(탈퇴는 DELETE /v1/users/me).
// 값은 @Valid가 보고 핸들러는 읽지 않는다
data class UserPatchRequest(@field:AssertFalse val deleted: Boolean)

// id는 토큰의 sub와 같은 사용자 id, roles는 지금 DB에 있는 역할(탈퇴한 계정은 DELETED뿐)
data class MeResponse(val id: UserId, val roles: List<UserRole>) {
    companion object {
        fun from(user: User) = MeResponse(user.id, user.grantedRoles)
    }
}
