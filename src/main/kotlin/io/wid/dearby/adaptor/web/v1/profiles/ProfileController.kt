package io.wid.dearby.adaptor.web.v1.profiles

import io.wid.dearby.adaptor.web.preferredLanguage
import io.wid.dearby.adaptor.web.v1.cards.CardProfileResponse
import io.wid.dearby.adaptor.web.v1.jobcategories.JobCategorySummaryResponse
import io.wid.dearby.adaptor.web.v1.organization.OrganizationSummaryResponse
import io.wid.dearby.adaptor.web.v1.rankcategories.RankCategorySummaryResponse
import io.wid.dearby.application.card.CardGrantService
import io.wid.dearby.application.profile.CurrentJobInput
import io.wid.dearby.application.profile.CurrentJobView
import io.wid.dearby.application.profile.ProfileJobInput
import io.wid.dearby.application.profile.ProfileJobsView
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.profile.ProfileView
import io.wid.dearby.application.profile.PublicProfileView
import io.wid.dearby.application.upload.FileChange
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.Language
import io.wid.dearby.domain.job.JobCategoryPath
import io.wid.dearby.domain.profile.Contact
import io.wid.dearby.domain.profile.ContactType
import io.wid.dearby.domain.profile.EmploymentStatus
import io.wid.dearby.domain.profile.ProfileEdit
import io.wid.dearby.domain.profile.ProfileLink
import io.wid.dearby.domain.profile.SocialLink
import io.wid.dearby.domain.profile.SocialLinkKind
import io.wid.dearby.domain.profile.SocialLinkType
import io.wid.dearby.domain.rank.RankCategoryPath
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.Optional
import java.util.UUID

// 프로필(docs/api/profile.md). API 주소는 모두 /v1/profiles 아래다(2026-11-09 사용자 결정, 웹 페이지 주소 /users/{핸들}과 다르다).
// 내 프로필은 /me로 가리키고 토큰의 사용자로 찾는다. 문자 그대로의 경로(/me, /handle/{handle})가 /{handle}보다 먼저 맞는다.
// 다른 사람 프로필만 토큰 없이(@PermitAll), 나머지는 로그인 필요(@RolesAllowed USER).
// 처음에는 프로필이 없어서 /me가 404 PROFILE_NOT_FOUND이고, 앱은 그때 만들기 화면을 띄워 POST로 만든다.
// 사진은 업로드 id로 받아(#130) 붙인 공개 키를 저장하고, 응답에서는 키를 공개 주소(imageUrl)로 바꾼다.
// 직업(#139)은 지금 상태·현직업·희망 직무로 받고 응답에는 조직 사슬과 분류 이름(Accept-Language로 고른 글 하나)을 붙인다. 옛 자유 글 job은 요청에서 읽지 않고(모르는 칸이라
// 무시) 응답에는 늘 null로 남긴다(웹·앱이 새 칸으로 옮긴 뒤 뺀다)
@RestController
@RequestMapping("/v1/profiles")
class ProfileController(
    private val profileService: ProfileService,
    private val cardGrantService: CardGrantService,
    private val uploadService: UploadService,
) {

    // 다른 사람의 공개용 프로필(시안 ㉗-i 교환 전): 핸들·이름·사진과 주인이 공개로 켠 항목만(#33). 비로그인도 이것을 본다(#18).
    // 로그인한 사람이 그 주인에게서 받은(거두지 않은) 명함이 있으면 같은 칸에 그 명함의 항목을 합치고 명함으로만 건네는 칸을 더한
    // CardProfileResponse를 준다(docs/api/card-exchange.md "명함을 받은 사람이 보는 프로필"). 그 밖의 사람(비로그인, 받지 않은 사람,
    // 거둔 뒤, 본인)에게는 지금까지와 같은 PublicProfileResponse다. 같은 주소의 응답이 토큰에 따라 달라 Vary: Authorization을 붙인다
    @PermitAll
    @GetMapping("/{handle}")
    fun get(
        @PathVariable("handle") handle: String,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
        user: User?,
    ): ResponseEntity<Any> {
        val language = preferredLanguage(acceptLanguage)
        val shared = user?.let { cardGrantService.sharedProfile(it, handle) }
        val body: Any = if (shared != null) {
            CardProfileResponse.from(shared, uploadService, language)
        } else {
            val publicProfile = profileService.publicProfile(handle)
            PublicProfileResponse.from(publicProfile, uploadService.publicUrl(publicProfile.profile.imageKey), language)
        }
        return ResponseEntity.ok().varyBy(HttpHeaders.AUTHORIZATION).body(body)
    }

    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/me")
    fun me(user: User, @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?) =
        myProfile(profileService.myProfile(user.id), acceptLanguage)

    // 핸들·이름은 꼭 넣는다. 이미 있으면 409 PROFILE_ALREADY_EXISTS
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @RequestBody request: ProfileRequest,
        user: User,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ) = myProfile(
        profileService.create(
            user.id,
            request.handle.orEmpty(),
            request.toEdit(),
            request.toJobInput(),
            request.imageUploadId,
        ),
        acceptLanguage,
    )

    // 보낸 칸만 바꾼다(핸들·사진 포함). 본문이 없거나 {}이면 아무것도 바꾸지 않고 200
    @RolesAllowed(UserRole.Name.USER)
    @PatchMapping("/me")
    fun patch(
        @RequestBody(required = false) request: ProfilePatchRequest?,
        user: User,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ): MyProfileResponse {
        val patch = request ?: ProfilePatchRequest()
        return myProfile(
            profileService.patch(user.id, patch.handle?.orElse(""), patch.toEdit(), patch.toJobInput(), patch.image()),
            acceptLanguage,
        )
    }

    private fun myProfile(profileView: ProfileView, acceptLanguage: String?) =
        myProfileResponse(profileView, uploadService, acceptLanguage)

    // 핸들 사용 가능 확인: 형식 틀림·예약어·사용 중을 reason(오류 응답의 code와 같은 값)으로 나눈다.
    // 내 지금 핸들은 쓸 수 있다고 답하므로 로그인 사용자 id가 필요하다
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/handle/{handle}")
    fun handleAvailability(@PathVariable("handle") handle: String, user: User): HandleAvailabilityResponse {
        val problem = profileService.checkHandle(user.id, handle)
        return HandleAvailabilityResponse(available = problem == null, reason = problem?.code)
    }
}

// 내 프로필 응답: 사진 키를 공개 주소로 바꾸고 직무 분류 이름은 Accept-Language로 고른다. 연락처 인증(이메일 #163, 전화 #164)도 이 모양을 돌려준다
fun myProfileResponse(profileView: ProfileView, uploadService: UploadService, acceptLanguage: String?) =
    MyProfileResponse.from(
        profileView,
        uploadService.publicUrl(profileView.profile.imageKey),
        preferredLanguage(acceptLanguage),
    )

// 만들기(POST) 본문. 핸들·이름이 빠지면 400이고 선택 항목은 빼거나 null이면 비운다. 공개 여부는 빼거나 null이면 비공개다(#33).
// imageUploadId는 PROFILE_IMAGE 용도로 올린 사진의 업로드 id다(빼거나 null이면 사진 없음, #130).
// 직업(#139): employmentStatus, currentJobs(고른 순서), desiredJobIds(직무 분류 id, 고른 순서). 빼거나 null이면 비운다.
// jobSeeking(구직 중, #233)은 지금 상태와 따로 켜고 빼거나 null이면 false다.
// realName(실명)은 선택이고 빼거나 null이면 비운다. name은 닉네임이다(칸 이름은 그대로 둔다)
data class ProfileRequest(
    val handle: String? = null,
    val name: String? = null,
    val realName: String? = null,
    val employmentStatus: EmploymentStatus? = null,
    val currentJobs: List<CurrentJobBody>? = null,
    val desiredJobIds: List<UUID>? = null,
    val jobSeeking: Boolean? = null,
    val jobPublic: Boolean? = null,
    val bio: String? = null,
    val bioPublic: Boolean? = null,
    val socialLinks: List<SocialLinkBody>? = null,
    val links: List<ProfileLinkBody>? = null,
    val contacts: List<ContactBody>? = null,
    val imageUploadId: UUID? = null,
) {
    // 나머지 규칙은 Profile.create가 확인한다. 핸들과 사진은 따로 넘긴다
    fun toEdit() = ProfileEdit(
        name = name,
        realName = realName.orEmpty(),
        jobSeeking = jobSeeking,
        jobPublic = jobPublic,
        bio = bio,
        bioPublic = bioPublic,
        socialLinks = socialLinks.orEmpty().map(SocialLinkBody::toSocialLink),
        links = links.orEmpty().map(ProfileLinkBody::toProfileLink),
        contacts = contacts.orEmpty().map(ContactBody::toContact),
    )

    fun toJobInput() = ProfileJobInput(
        employmentStatus = Optional.ofNullable(employmentStatus),
        currentJobs = currentJobs.orEmpty().map(CurrentJobBody::toInput),
        desiredJobIds = desiredJobIds.orEmpty(),
    )
}

// 고치기(PATCH) 본문: 보낸 칸만 바꾼다. 칸마다 안 보냄(null)·null을 보냄(Optional.empty, Jackson이 JSON null을 빈 Optional로 읽는다)·값으로 나뉜다.
// null을 보낸 칸은 빈 값으로 넘겨 선택 칸(job·bio)과 socialLinks·links·contacts는 비우고, 핸들·이름은 형식·필수 규칙에 걸려 400이 되게 한다.
// 공개 여부(jobPublic·bioPublic)와 구직 중(jobSeeking, #233)은 안 보냄과 null을 가르지 않는다: 둘 다 그대로 둔다.
// imageUploadId는 bio와 같다: 빼면 사진을 그대로, null이면 지우고, 업로드 id면 그 사진으로 바꾼다(#130).
// 직업(#139)도 같다: employmentStatus는 빼면 그대로·null이면 비우고, currentJobs·desiredJobIds는 빼면 그대로·null이나 빈 배열이면 모두 지운다.
// realName(실명)은 bio와 같다: 빼면 그대로, null이나 빈 문자열이면 비우고, 값이면 바꾼다
data class ProfilePatchRequest(
    val handle: Optional<String>? = null,
    val name: Optional<String>? = null,
    val realName: Optional<String>? = null,
    val employmentStatus: Optional<EmploymentStatus>? = null,
    val currentJobs: Optional<List<CurrentJobBody>>? = null,
    val desiredJobIds: Optional<List<UUID>>? = null,
    val jobSeeking: Boolean? = null,
    val jobPublic: Boolean? = null,
    val bio: Optional<String>? = null,
    val bioPublic: Boolean? = null,
    val socialLinks: Optional<List<SocialLinkBody>>? = null,
    val links: Optional<List<ProfileLinkBody>>? = null,
    val contacts: Optional<List<ContactBody>>? = null,
    val imageUploadId: Optional<UUID>? = null,
) {
    // 핸들 밖의 칸(Profile.edit). 핸들은 handle?.orElse("")로 따로 넘긴다
    fun toEdit() = ProfileEdit(
        name = name?.orElse(""),
        realName = realName?.orElse(""),
        jobSeeking = jobSeeking,
        jobPublic = jobPublic,
        bio = bio?.orElse(""),
        bioPublic = bioPublic,
        socialLinks = socialLinks?.orElse(emptyList())?.map(SocialLinkBody::toSocialLink),
        links = links?.orElse(emptyList())?.map(ProfileLinkBody::toProfileLink),
        contacts = contacts?.orElse(emptyList())?.map(ContactBody::toContact),
    )

    fun toJobInput() = ProfileJobInput(
        employmentStatus = employmentStatus,
        currentJobs = currentJobs?.orElse(emptyList())?.map(CurrentJobBody::toInput),
        desiredJobIds = desiredJobIds?.orElse(emptyList()),
    )

    fun image(): FileChange? = imageUploadId?.let { it.map<FileChange>(FileChange::Attach).orElse(FileChange.Remove) }
}

// 요청과 응답이 같은 모양이다. type은 소문자(github·linkedin·behance·pinterest·threads·tiktok·facebook·x·notion).
// username은 그 서비스의 사용자 이름이고
// 주소는 클라이언트가 붙인다. Notion만 username 대신 url(페이지 주소)이고 다른 쪽 칸은 null이다.
// public은 교환 전 프로필에 보일지(요청에서 빼거나 null이면 비공개, #33)
data class SocialLinkBody(
    val type: String,
    val username: String? = null,
    val url: String? = null,
    val public: Boolean? = null,
) {
    // 모르는 종류는 400. 연결 종류(github)와 값의 형식은 SocialLink.entered가 본다. 종류에 맞지 않는 쪽 칸은 보지 않는다
    fun toSocialLink(): SocialLink {
        val socialLinkType = SocialLinkType.fromApiName(type) ?: throw InvalidInputException("모르는 소셜 링크 종류입니다")
        val value = if (socialLinkType.kind == SocialLinkKind.PAGE_URL) url else username
        return SocialLink.entered(socialLinkType, value, public == true)
    }

    companion object {
        fun from(socialLink: SocialLink) = SocialLinkBody(
            type = socialLink.type.apiName,
            username = socialLink.usernameOrNull(),
            url = socialLink.urlOrNull(),
            public = socialLink.isPublic,
        )
    }
}

// 요청과 응답이 같은 모양이다. title은 선택, public은 SocialLinkBody와 같다
data class ProfileLinkBody(val url: String, val title: String? = null, val public: Boolean? = null) {
    fun toProfileLink() = ProfileLink.entered(url, title, public == true)
}

// 요청과 응답이 같은 모양이다. type은 소문자(email·phone·instagram·discord·line·whatsapp), value는 이메일 주소·전화번호·사용자 이름·LINE ID·
// WhatsApp 번호(국제 형식의 숫자만)다 (Instagram·LINE·WhatsApp 주소는 클라이언트가 붙인다). externalId는 연결 종류의 그 계정 id(디스코드 사용자 id, 프로필 주소에 쓴다, #59)이고
// 다른 종류는 null이다. 요청에서는 보지 않는다. public은 SocialLinkBody와 같다.
// verified는 인증을 거친 값인지다(이메일 #163, 전화 #164): 이메일·전화만 true·false이고 다른 종류는 null이다. 요청에서는 보지 않는다(externalId와 같다)
data class ContactBody(
    val type: String,
    val value: String? = null,
    val externalId: String? = null,
    val public: Boolean? = null,
    val verified: Boolean? = null,
) {
    // 모르는 종류는 400. 연결 종류(discord)와 값의 형식은 Contact.entered가 본다
    fun toContact(): Contact {
        val contactType = ContactType.fromApiName(type) ?: throw InvalidInputException("모르는 연락처 종류입니다")
        return Contact.entered(contactType, value, public == true)
    }

    companion object {
        fun from(contact: Contact) = ContactBody(
            contact.type.apiName,
            contact.value,
            contact.externalId,
            contact.isPublic,
            contact.verifiedOrNull(),
        )
    }
}

// 현직업 요청 하나(#139): 조직은 organizationId(목록에서 고름)나 organizationName(목록에 없어 새로 넣음, 미확인 조직) 가운데 하나,
// jobId는 직무 분류 id(어느 깊이든, 학생처럼 직무가 없으면 빼거나 null), rankId는 직급 분류 id(어느 깊이든, 없으면 빼거나 null, #227)
data class CurrentJobBody(
    val organizationId: UUID? = null,
    val organizationName: String? = null,
    val jobId: UUID? = null,
    val rankId: UUID? = null,
) {
    fun toInput() = CurrentJobInput(organizationId, organizationName, jobId, rankId)
}

// 고른 직무 분류: id·이름과 조상 사슬(맨 위부터 바로 위 부모까지, 맨 위 단계면 빈 목록). 이름은 모두 고른 언어의 글 하나다.
// 화면은 이름만 보이고 필요하면 사슬로 묶는다
data class JobCategoryRefResponse(val id: UUID, val name: String, val ancestors: List<JobCategorySummaryResponse>) {
    companion object {
        fun from(path: JobCategoryPath, language: Language?) = JobCategoryRefResponse(
            path.category.id,
            path.category.name.pick(language),
            path.ancestors.map { JobCategorySummaryResponse.from(it, language) },
        )
    }
}

// 고른 직급 분류(#227): 직무의 JobCategoryRefResponse와 같은 모양(id·이름과 조상 사슬, 이름은 고른 언어의 글 하나)
data class RankCategoryRefResponse(val id: UUID, val name: String, val ancestors: List<RankCategorySummaryResponse>) {
    companion object {
        fun from(path: RankCategoryPath, language: Language?) = RankCategoryRefResponse(
            path.category.id,
            path.category.name.pick(language),
            path.ancestors.map { RankCategorySummaryResponse(it.id, it.name.pick(language)) },
        )
    }
}

// 현직업의 조직: 프로그램 응답의 organization과 같은 모양(요약 다섯 칸과 상위 조직 사슬)에 확인 여부를 더한다. 썸네일 칸 kind ·
// homepageDomain(#176)은 그 뒤에 더했다. region은 주소에서 계산한 지역이다(#212, 같은 이름의 학교를 가른다).
// 미확인 조직(verified false)은 조직 화면이 없어(GET /v1/organizations/{id}가 404) 화면이 누를 수 없게 그린다
data class CurrentJobOrganizationResponse(
    val id: UUID,
    val name: String,
    val logoUrl: String?,
    val brandColor: String?,
    val initial: String,
    val ancestors: List<OrganizationSummaryResponse>,
    val verified: Boolean,
    val kind: String?,
    val homepageDomain: String?,
    val autoIconUrl: String?,
    val region: String?,
)

// 현직업 하나: 조직과 고른 직무 분류(없으면 null), 고른 직급 분류(없으면 null, #227에서 끝에 더했다).
// 화면의 경로 줄은 조직 사슬 › 조직 · 분류 이름(삼성 › 삼성전자 · 백엔드)
data class CurrentJobResponse(
    val organization: CurrentJobOrganizationResponse,
    val job: JobCategoryRefResponse?,
    val rank: RankCategoryRefResponse?,
) {
    companion object {
        fun from(view: CurrentJobView, language: Language?) = with(view.organization) {
            CurrentJobResponse(
                CurrentJobOrganizationResponse(
                    id = organization.organization.id,
                    name = organization.organization.name,
                    logoUrl = organization.logoUrl,
                    brandColor = organization.organization.brandColor,
                    initial = organization.organization.initial,
                    ancestors = ancestors.map(OrganizationSummaryResponse::from),
                    verified = organization.organization.verified,
                    kind = organization.organization.attributes.kind?.name,
                    homepageDomain = organization.organization.attributes.homepageDomain,
                    autoIconUrl = organization.autoIconUrl,
                    region = organization.organization.attributes.address?.region,
                ),
                view.job?.let { JobCategoryRefResponse.from(it, language) },
                view.rank?.let { RankCategoryRefResponse.from(it, language) },
            )
        }
    }
}

internal fun ProfileJobsView.currentJobResponses(language: Language?) =
    currentJobs.map { CurrentJobResponse.from(it, language) }

internal fun ProfileJobsView.desiredJobResponses(language: Language?) =
    desiredJobs.map { JobCategoryRefResponse.from(it, language) }

// 선택 항목은 비었으면 null, socialLinks는 입력한 것과 연결한 것(github)을 합쳐
// 종류 순서(github, linkedin, behance, pinterest, threads, tiktok, facebook, x, notion),
// links는 넣은 순서, contacts는 입력한 것과 연결한 디스코드를 합쳐 종류 순서(email, phone, instagram, discord, line, whatsapp),
// joinedAt은 가입 시각(프로필을 만든 시각). 공개 여부(jobPublic·bioPublic·항목의 public)를 함께 준다.
// imageUrl은 사진의 공개 주소(없거나 이 서버에 공개 주소 설정이 없으면 null). 칸은 joinedAt 뒤에 더했다(#130).
// 직업(#139)은 imageUrl 뒤에 더했다: employmentStatus(없으면 null), currentJobs·desiredJobs(고른 순서, 늘 배열). job은 늘 null이다(곧 없앤다).
// 구직 중 jobSeeking(#233, 늘 불리언)은 desiredJobs 뒤에 더했다.
// 실명 realName(없으면 null)은 jobSeeking 뒤에 더했다. 내 프로필에만 싣는다: 공개용 프로필(PublicProfileResponse)과 신청자 · 참가자 응답에는 없다
data class MyProfileResponse(
    val handle: String,
    val name: String,
    val job: String?,
    val jobPublic: Boolean,
    val bio: String?,
    val bioPublic: Boolean,
    val socialLinks: List<SocialLinkBody>,
    val links: List<ProfileLinkBody>,
    val contacts: List<ContactBody>,
    val joinedAt: OffsetDateTime,
    val imageUrl: String?,
    val employmentStatus: EmploymentStatus?,
    val currentJobs: List<CurrentJobResponse>,
    val desiredJobs: List<JobCategoryRefResponse>,
    val jobSeeking: Boolean,
    val realName: String?,
) {
    companion object {
        fun from(profileView: ProfileView, imageUrl: String?, language: Language?) = with(profileView) {
            MyProfileResponse(
                handle = profile.handle,
                name = profile.name,
                job = null,
                jobPublic = profile.jobPublic,
                bio = profile.bio,
                bioPublic = profile.bioPublic,
                socialLinks = profile.socialLinks.map(SocialLinkBody::from),
                links = profile.links.map { ProfileLinkBody(it.url, it.title, it.isPublic) },
                contacts = profile.contacts.map(ContactBody::from),
                joinedAt = profile.createdAt,
                imageUrl = imageUrl,
                employmentStatus = profile.employmentStatus,
                currentJobs = jobs.currentJobResponses(language),
                desiredJobs = jobs.desiredJobResponses(language),
                jobSeeking = profile.jobSeeking,
                realName = profile.realName,
            )
        }
    }
}

// 공개용 프로필(#33, Profile.publicView): 핸들·이름·사진(imageUrl, #130)은 늘 싣고 직업·소개는 공개로 켰을 때만(아니면 null, 직업의
// 현직업·희망 직무는 빈 배열, 구직 중은 false, #139·#233. job은 늘 null),
// 소셜 링크·링크·연락처는 공개로 켠 것만 싣는다. 항목에 공개 여부는 싣지 않는다
data class PublicProfileResponse(
    val handle: String,
    val name: String,
    val job: String?,
    val bio: String?,
    val socialLinks: List<PublicSocialLinkResponse>,
    val links: List<PublicProfileLinkResponse>,
    val contacts: List<PublicContactResponse>,
    val imageUrl: String?,
    val employmentStatus: EmploymentStatus?,
    val currentJobs: List<CurrentJobResponse>,
    val desiredJobs: List<JobCategoryRefResponse>,
    val jobSeeking: Boolean,
) {
    companion object {
        fun from(view: PublicProfileView, imageUrl: String?, language: Language?) = with(view) {
            PublicProfileResponse(
                handle = profile.handle,
                name = profile.name,
                job = null,
                bio = profile.bio,
                socialLinks = profile.socialLinks.map {
                    PublicSocialLinkResponse(it.type.apiName, it.usernameOrNull(), it.urlOrNull())
                },
                links = profile.links.map { PublicProfileLinkResponse(it.url, it.title) },
                contacts = profile.contacts.map {
                    PublicContactResponse(it.type.apiName, it.value, it.externalId, it.verifiedOrNull())
                },
                imageUrl = imageUrl,
                employmentStatus = profile.employmentStatus,
                currentJobs = jobs.currentJobResponses(language),
                desiredJobs = jobs.desiredJobResponses(language),
                jobSeeking = profile.jobSeeking,
            )
        }
    }
}

// SocialLinkBody에서 공개 여부를 뺀 모양이다
data class PublicSocialLinkResponse(val type: String, val username: String?, val url: String?)

// 응답의 username·url 칸: Notion은 url, 다른 종류는 username에 값을 싣는다
private fun SocialLink.usernameOrNull() = value.takeIf { type.kind != SocialLinkKind.PAGE_URL }

private fun SocialLink.urlOrNull() = value.takeIf { type.kind == SocialLinkKind.PAGE_URL }

data class PublicProfileLinkResponse(val url: String, val title: String?)

// ContactBody에서 공개 여부를 뺀 모양이다. 공개로 켠 항목만 실리므로 디스코드 id도 공개로 켰을 때만 나간다.
// verified는 ContactBody와 같다(이메일·전화만 true·false)
data class PublicContactResponse(val type: String, val value: String, val externalId: String?, val verified: Boolean?)

// 응답의 verified 칸: 인증할 수 있는 종류(이메일·전화)만 값이 있다
private fun Contact.verifiedOrNull(): Boolean? = isVerified.takeIf { type.verifiable }

// available이 false면 reason은 HANDLE_INVALID·HANDLE_RESERVED·HANDLE_TAKEN 중 하나다
data class HandleAvailabilityResponse(val available: Boolean, val reason: String?)
