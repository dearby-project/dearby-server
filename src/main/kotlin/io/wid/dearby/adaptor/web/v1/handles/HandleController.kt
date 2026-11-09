package io.wid.dearby.adaptor.web.v1.handles

import io.wid.dearby.adaptor.web.userId
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

// 핸들 사용 가능 확인(docs/api/profile.md "사용 가능 확인"). 만들기 화면과 핸들 바꾸기 시트가 입력하는 동안 부른다. 로그인 필요(@RolesAllowed USER).
// 내 지금 핸들과 내가 30일 안에 놓은 옛 핸들은 쓸 수 있다고 답하므로 로그인 사용자 id가 필요하다
@RestController
@RequestMapping("/v1/handles")
class HandleController(private val profileService: ProfileService) {

    // 형식 틀림·예약어·사용 중을 reason(오류 응답의 code와 같은 값)으로 나눈다
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/{handle}")
    fun availability(
        @AuthenticationPrincipal jwt: Jwt,
        @PathVariable("handle") handle: String,
    ): HandleAvailabilityResponse {
        val problem = profileService.checkHandle(jwt.userId(), handle)
        return HandleAvailabilityResponse(available = problem == null, reason = problem?.code)
    }
}

// available이 false면 reason은 HANDLE_INVALID·HANDLE_RESERVED·HANDLE_TAKEN 중 하나다
data class HandleAvailabilityResponse(val available: Boolean, val reason: String?)
