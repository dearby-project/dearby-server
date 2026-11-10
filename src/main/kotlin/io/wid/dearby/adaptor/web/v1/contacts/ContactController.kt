package io.wid.dearby.adaptor.web.v1.contacts

import io.wid.dearby.adaptor.web.v1.profiles.ContactBody
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.domain.profile.ContactType
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

// 연결 종류의 연락처(docs/api/profile.md "연락처"). 주소의 종류 이름(discord)이 토큰 사용자의 그 연락처를 가리킨다
// (/v1/social-links/github와 같은 방식). 디스코드는 연결(POST /v1/identities/discord)로 들어오므로 여기서는 공개 여부만 바꾼다.
// 이메일·전화·Instagram·LINE·WhatsApp은 PATCH /v1/profiles/me의 contacts로 고친다. 로그인 필요(@RolesAllowed USER)
@RestController
@RequestMapping("/v1/contacts")
class ContactController(private val profileService: ProfileService) {

    // 교환 전 프로필에 보일지 켜고 끈다(#33). 프로필이 없으면 404 PROFILE_NOT_FOUND, 디스코드가 연결돼 있지 않으면 404
    @RolesAllowed(UserRole.Name.USER)
    @PatchMapping("/discord")
    fun changeDiscord(@RequestBody request: ContactPatchRequest, user: User) = ContactBody.from(
        profileService.changeContactVisibility(user.id, ContactType.DISCORD, request.public),
    )
}

// 연결 종류의 연락처 고치기 본문: 공개 여부만 바꾼다(빠지면 400)
data class ContactPatchRequest(val public: Boolean)
