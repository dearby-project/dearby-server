package io.wid.dearby.adaptor.web.v1.profiles

import io.wid.dearby.application.profile.ProfilePatch
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.profile.ProfileFields
import io.wid.dearby.domain.profile.ProfileLink
import io.wid.dearby.domain.profile.SocialLink
import io.wid.dearby.domain.profile.SocialLinkType
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.Optional

// 프로필(docs/api/profile.md). API 주소는 모두 /v1/profiles 아래다(2026-11-09 사용자 결정, 웹 페이지 주소 /users/{핸들}과 다르다).
// 내 프로필은 /me로 가리키고 토큰의 사용자로 찾는다. 문자 그대로의 경로(/me, /handle/{handle})가 /{handle}보다 먼저 맞는다.
// 다른 사람 프로필만 토큰 없이(@PermitAll), 나머지는 로그인 필요(@RolesAllowed USER).
// 처음에는 프로필이 없어서 /me가 404 PROFILE_NOT_FOUND이고, 앱은 그때 만들기 화면을 띄워 POST로 만든다
@RestController
@RequestMapping("/v1/profiles")
class ProfileController(private val profileService: ProfileService) {

    // 다른 사람의 기본 프로필(시안 ㉗-i 교환 전): 이름·핸들·직업·소개만. 비로그인도 이것을 본다(2026-11-09 사용자 결정, #18).
    // 명함을 교환한 사람에게 더 보여 줄 때 User?를 받는다
    @PermitAll
    @GetMapping("/{handle}")
    fun get(@PathVariable("handle") handle: String) = BasicProfileResponse.from(profileService.findByHandle(handle))

    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/me")
    fun me(user: User) = MyProfileResponse.from(profileService.myProfile(user.id))

    // 핸들·이름은 꼭 넣는다. 이미 있으면 409 PROFILE_ALREADY_EXISTS
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@RequestBody request: ProfileRequest, user: User) =
        MyProfileResponse.from(profileService.create(user.id, request.handle.orEmpty(), request.toFields()))

    // 보낸 칸만 바꾼다(핸들 포함). 본문이 없거나 {}이면 아무것도 바꾸지 않고 200
    @RolesAllowed(UserRole.Name.USER)
    @PatchMapping("/me")
    fun patch(@RequestBody(required = false) request: ProfilePatchRequest?, user: User) =
        MyProfileResponse.from(profileService.patch(user.id, request?.toPatch() ?: ProfilePatch()))

    // 핸들 사용 가능 확인: 형식 틀림·예약어·사용 중을 reason(오류 응답의 code와 같은 값)으로 나눈다.
    // 내 지금 핸들은 쓸 수 있다고 답하므로 로그인 사용자 id가 필요하다
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/handle/{handle}")
    fun handleAvailability(@PathVariable("handle") handle: String, user: User): HandleAvailabilityResponse {
        val problem = profileService.checkHandle(user.id, handle)
        return HandleAvailabilityResponse(available = problem == null, reason = problem?.code)
    }
}

// 만들기(POST) 본문. 핸들·이름이 빠지면 400이고 선택 항목은 빼거나 null이면 비운다
data class ProfileRequest(
    val handle: String? = null,
    val name: String? = null,
    val job: String? = null,
    val bio: String? = null,
    val socialLinks: List<SocialLinkBody>? = null,
    val links: List<ProfileLinkBody>? = null,
) {
    // 나머지 규칙은 ProfileService가 ProfileFields.normalized로 확인한다
    fun toFields() = ProfileFields(
        name = name.orEmpty(),
        job = job,
        bio = bio,
        socialLinks = socialLinks.orEmpty().map(SocialLinkBody::toSocialLink),
        links = links.orEmpty().map(ProfileLinkBody::toProfileLink),
    )
}

// 고치기(PATCH) 본문: 보낸 칸만 바꾼다. 칸마다 안 보냄(null)·null을 보냄(Optional.empty, Jackson이 JSON null을 빈 Optional로 읽는다)·값으로 나뉜다.
// null을 보낸 칸은 빈 값으로 넘겨 선택 칸(job·bio)과 socialLinks·links는 비우고, 핸들·이름은 형식·필수 규칙에 걸려 400이 되게 한다
data class ProfilePatchRequest(
    val handle: Optional<String>? = null,
    val name: Optional<String>? = null,
    val job: Optional<String>? = null,
    val bio: Optional<String>? = null,
    val socialLinks: Optional<List<SocialLinkBody>>? = null,
    val links: Optional<List<ProfileLinkBody>>? = null,
) {
    fun toPatch() = ProfilePatch(
        handle = handle?.orElse(""),
        name = name?.orElse(""),
        job = job?.orElse(""),
        bio = bio?.orElse(""),
        socialLinks = socialLinks?.orElse(emptyList())?.map(SocialLinkBody::toSocialLink),
        links = links?.orElse(emptyList())?.map(ProfileLinkBody::toProfileLink),
    )
}

// 요청과 응답이 같은 모양이다. type은 소문자(github·linkedin·behance·pinterest), username은 그 서비스의 사용자 이름(주소는 클라이언트가 붙인다)
data class SocialLinkBody(val type: String, val username: String) {
    // 모르는 종류만 여기서 400으로 막는다. 연결 종류(github)와 사용자 이름 형식은 ProfileFields.normalized가 본다
    fun toSocialLink() = SocialLink(
        SocialLinkType.fromApiName(type) ?: throw InvalidInputException("모르는 소셜 링크 종류입니다"),
        username,
    )
}

// 요청과 응답이 같은 모양이다. title은 선택
data class ProfileLinkBody(val url: String, val title: String? = null) {
    fun toProfileLink() = ProfileLink(url, title)
}

// 선택 항목은 비었으면 null, socialLinks는 입력한 것과 연결한 것(github)을 합쳐 종류 순서(github, linkedin, behance, pinterest),
// links는 넣은 순서, joinedAt은 가입 시각(프로필을 만든 시각)
data class MyProfileResponse(
    val handle: String,
    val name: String,
    val job: String?,
    val bio: String?,
    val socialLinks: List<SocialLinkBody>,
    val links: List<ProfileLinkBody>,
    val joinedAt: OffsetDateTime,
) {
    companion object {
        fun from(profile: Profile): MyProfileResponse {
            val fields = profile.fields
            return MyProfileResponse(
                handle = profile.handle,
                name = fields.name,
                job = fields.job,
                bio = fields.bio,
                socialLinks = profile.allSocialLinks.map { SocialLinkBody(it.type.apiName, it.username) },
                links = fields.links.map { ProfileLinkBody(it.url, it.title) },
                joinedAt = profile.createdAt,
            )
        }
    }
}

data class BasicProfileResponse(val handle: String, val name: String, val job: String?, val bio: String?) {
    companion object {
        fun from(profile: Profile) =
            BasicProfileResponse(profile.handle, profile.fields.name, profile.fields.job, profile.fields.bio)
    }
}

// available이 false면 reason은 HANDLE_INVALID·HANDLE_RESERVED·HANDLE_TAKEN 중 하나다
data class HandleAvailabilityResponse(val available: Boolean, val reason: String?)
