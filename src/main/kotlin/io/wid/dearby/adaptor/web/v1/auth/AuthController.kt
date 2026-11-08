package io.wid.dearby.adaptor.web.v1.auth

import io.wid.dearby.application.auth.TokenPair
import io.wid.dearby.application.auth.TokenRefreshService
import jakarta.annotation.security.PermitAll
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

// refresh·로그아웃(docs/api/auth.md). 토큰 없이 받는다(@PermitAll)
@RestController
@RequestMapping("/v1/auth")
class AuthController(private val tokenRefreshService: TokenRefreshService) {

    // 받은 refresh token은 폐기하고 새 쌍을 준다(회전). 없거나 만료·이미 쓴 토큰이면 401
    @PermitAll
    @PostMapping("/refresh")
    fun refresh(@Valid @RequestBody request: RefreshRequest): TokenPair =
        tokenRefreshService.refresh(request.refreshToken)

    // 이미 무효인 토큰이어도 204
    @PermitAll
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun logout(@Valid @RequestBody request: RefreshRequest) = tokenRefreshService.logout(request.refreshToken)

    data class RefreshRequest(@field:NotBlank val refreshToken: String)
}
