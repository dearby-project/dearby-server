package io.wid.dearby.adaptor.web.v1.users

import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

// 사용자를 핸들로 찾아 기본 프로필을 준다(docs/api/profile.md "다른 사람 프로필"): 이름·핸들·직업·소개만(시안 ㉗-i 교환 전).
// 로그인 필요(@RolesAllowed USER). 30일 안에 놓인 옛 핸들이면 주인의 지금 프로필을 주므로 응답의 handle이 요청과 다르다(웹은 그 핸들의 주소로 보낸다)
@RestController
@RequestMapping("/v1/users")
class UserController(private val profileService: ProfileService) {

    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/{handle}")
    fun get(@PathVariable("handle") handle: String) = BasicProfileResponse.from(profileService.findByHandle(handle))
}

data class BasicProfileResponse(val handle: String, val name: String, val job: String?, val bio: String?) {
    companion object {
        fun from(profile: Profile) =
            BasicProfileResponse(profile.handle, profile.fields.name, profile.fields.job, profile.fields.bio)
    }
}
