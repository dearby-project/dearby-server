package io.wid.dearby.adaptor.web.v1.me

import io.wid.dearby.adaptor.web.userId
import io.wid.dearby.application.profile.MyProfile
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.profile.ProfileFields
import io.wid.dearby.domain.profile.SocialLink
import io.wid.dearby.domain.profile.SocialLinkType
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime

// 내 프로필(docs/api/profile.md "내 프로필"). 로그인 필요(@RolesAllowed USER).
// 처음에는 없어서 GET·PUT이 404 PROFILE_NOT_FOUND이고, 앱은 그때 만들기 화면을 띄워 POST로 만든다
@RestController
@RequestMapping("/v1/me/profile")
class MyProfileController(private val profileService: ProfileService) {

    @RolesAllowed(UserRole.Name.USER)
    @GetMapping
    fun get(@AuthenticationPrincipal jwt: Jwt) = MyProfileResponse.from(profileService.myProfile(jwt.userId()))

    // 핸들·이름은 꼭 넣는다. 이미 있으면 409 PROFILE_ALREADY_EXISTS
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@AuthenticationPrincipal jwt: Jwt, @RequestBody request: ProfileRequest) =
        MyProfileResponse.from(profileService.create(jwt.userId(), request.handle.orEmpty(), request.toFields()))

    // 프로필 수정의 완료: 핸들 밖의 항목을 통째로 저장한다(보내지 않거나 null인 선택 항목은 지운다). handle은 무시한다
    @RolesAllowed(UserRole.Name.USER)
    @PutMapping
    fun update(@AuthenticationPrincipal jwt: Jwt, @RequestBody request: ProfileRequest) =
        MyProfileResponse.from(profileService.update(jwt.userId(), request.toFields()))

    @RolesAllowed(UserRole.Name.USER)
    @PutMapping("/handle")
    fun changeHandle(@AuthenticationPrincipal jwt: Jwt, @RequestBody request: HandleRequest) =
        MyProfileResponse.from(profileService.changeHandle(jwt.userId(), request.handle.orEmpty()))

    // 형식 틀림·예약어·사용 중을 reason(오류 응답의 code와 같은 값)으로 나눈다. handle을 빼면 형식 틀림
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/handle/availability")
    fun handleAvailability(
        @AuthenticationPrincipal jwt: Jwt,
        @RequestParam("handle", defaultValue = "") handle: String,
    ): HandleAvailabilityResponse {
        val problem = profileService.checkHandle(jwt.userId(), handle)
        return HandleAvailabilityResponse(available = problem == null, reason = problem?.code)
    }
}

// 만들기(POST)와 고치기(PUT) 본문. handle은 만들 때만 쓴다. 핸들·이름이 빠지면 400이고 선택 항목은 빼거나 null이면 비운다
data class ProfileRequest(
    val handle: String? = null,
    val name: String? = null,
    val job: String? = null,
    val bio: String? = null,
    val bioLink: String? = null,
    val socialLinks: List<SocialLinkBody>? = null,
) {
    // 모르는 소셜 링크 종류만 여기서 400으로 막는다. 나머지 규칙은 ProfileService가 ProfileFields.normalized로 확인한다
    fun toFields() = ProfileFields(
        name = name.orEmpty(),
        job = job,
        bio = bio,
        bioLink = bioLink,
        socialLinks = socialLinks.orEmpty().map {
            val type = SocialLinkType.fromApiName(it.type) ?: throw InvalidInputException("모르는 소셜 링크 종류입니다")
            SocialLink(type, it.url)
        },
    )
}

data class HandleRequest(val handle: String? = null)

// 요청과 응답이 같은 모양이다. type은 소문자(github·instagram)
data class SocialLinkBody(val type: String, val url: String)

// 선택 항목은 비었으면 null, socialLinks는 종류 순서(github, instagram), joinedAt은 가입 시각
data class MyProfileResponse(
    val handle: String,
    val name: String,
    val job: String?,
    val bio: String?,
    val bioLink: String?,
    val socialLinks: List<SocialLinkBody>,
    val joinedAt: OffsetDateTime,
) {
    companion object {
        fun from(myProfile: MyProfile): MyProfileResponse {
            val fields = myProfile.profile.fields
            return MyProfileResponse(
                handle = myProfile.profile.handle,
                name = fields.name,
                job = fields.job,
                bio = fields.bio,
                bioLink = fields.bioLink,
                socialLinks = fields.socialLinks.map { SocialLinkBody(it.type.apiName, it.url) },
                joinedAt = myProfile.joinedAt,
            )
        }
    }
}

// available이 false면 reason은 HANDLE_INVALID·HANDLE_RESERVED·HANDLE_TAKEN 중 하나다
data class HandleAvailabilityResponse(val available: Boolean, val reason: String?)
