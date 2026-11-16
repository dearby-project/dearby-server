package io.wid.dearby.domain.profile

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.job.JobCategoryId
import java.time.OffsetDateTime
import java.util.Optional

// 프로필 집합(docs/api/profile.md): 프로필과 소셜 링크·링크·연락처. user와 따로 둔 도메인이고 사용자 id로만 user를 가리킨다.
// 2026-11-09 사용자 결정(#35): 불변이고 바꾸기는 메서드가 새 프로필을 돌려준다. 칸 규칙은 init이 보므로 copy로도 어길 수 없다.
// 저장소로 하는 확인(핸들 사용 중)·외부 확인(GitHub 계정)과 시각은 application이 넘긴다.
// handle은 소문자로 바꾼 값이다(HandleRules). init은 형식만 보고 예약어·사용 중은 새로 정할 때(create·changeHandle)만 막는다:
// 예약어를 늘려도 이미 그 핸들을 쓰는 사람은 그대로 둔다.
// 길이는 시안에 숫자가 없어 화면 배치(㉗-a)로 정했다: 이름은 한 줄, 소개는 최대 3줄. DB 칸 길이와 같아야 한다.
// 직업은 자유 글 대신 지금 상태(employmentStatus)·현직업(currentJobs, 고른 순서)·희망 직무(desiredJobs, 직무 분류 id, 고른 순서)다(#139).
// 구직 중(jobSeeking, #233)은 지금 상태와 따로 켜는 칸이다: 재직 + 구직 중 = 이직 중이고 현직업은 그대로 남는다.
// 넷 가운데 하나라도 있어야 jobPublic을 켤 수 있다. 자유 글 직업(profiles.job)은 V28이 지웠고 더 쓰지 않는다.
// socialLinks는 종류 순서이고 연결 종류(GitHub)도 함께 담는다. links는 넣은 순서다.
// contacts는 종류 순서이고 연결 종류(디스코드)도 함께 담는다. 디스코드는 저장소가 연결된 디스코드 계정에서 읽어 채우고(#49)
// 여기서는 공개 여부만 바꾼다.
// jobPublic·bioPublic과 항목의 isPublic은 교환 전 프로필에 보일지다(#33). createdAt은 프로필을 만든 시각이고 가입 시각(joinedAt)으로 보인다(#25).
// imageKey는 프로필 사진의 공개 키(UploadService.attach가 준 키, #130)다. 주소가 아니라 키라서 응답에서 공개 주소와 합친다.
// 사진은 이름처럼 늘 공개다(공개 여부 없음). 로그인 제공자의 아바타(user_identities.avatar_url)와는 따로다.
// name은 닉네임이다(늘 공개, 칸 이름은 그대로 둔다). realName은 실명이고 본인만 본다(2026-11-16 결정, dearby-contracts
// product/05-profile.md): publicView에 넣지 않고 공개 여부도 없다. 다른 사람에게는 명함(domain/card)에 담았을 때만 건넨다
data class Profile(
    val userId: UserId,
    val handle: String,
    val name: String,
    val realName: String?,
    val employmentStatus: EmploymentStatus?,
    val currentJobs: List<CurrentJob>,
    val desiredJobs: List<JobCategoryId>,
    val jobSeeking: Boolean,
    val jobPublic: Boolean,
    val bio: String?,
    val bioPublic: Boolean,
    val socialLinks: List<SocialLink>,
    val links: List<ProfileLink>,
    val contacts: List<Contact>,
    val createdAt: OffsetDateTime,
    val imageKey: String? = null,
) {
    init {
        if (HandleRules.problemOf(handle) == HandleProblem.INVALID) {
            throw ProfileErrors.handle(HandleProblem.INVALID, handle)
        }
        if (name.isEmpty()) throw InvalidInputException("이름을 입력해 주세요")
        requireText(name, "이름", NAME_MAX)
        requireText(realName, "실명", REAL_NAME_MAX)
        requireText(bio, "소개", BIO_MAX, multiline = true)
        if (bio != null && bio.lines().size > BIO_MAX_LINES) {
            throw InvalidInputException("소개는 ${BIO_MAX_LINES}줄까지 쓸 수 있습니다")
        }
        if (currentJobs.size > CURRENT_JOBS_MAX) throw InvalidInputException("현직업은 ${CURRENT_JOBS_MAX}개까지 넣을 수 있습니다")
        if (currentJobs.distinctBy { it.organizationId to it.jobCategoryId }.size != currentJobs.size) {
            throw InvalidInputException("같은 현직업이 두 번 들어 있습니다")
        }
        if (employmentStatus == EmploymentStatus.UNEMPLOYED && currentJobs.isNotEmpty()) {
            throw InvalidInputException("무직이면 현직업을 넣을 수 없습니다")
        }
        if (desiredJobs.size > DESIRED_JOBS_MAX) throw InvalidInputException("희망 직무는 ${DESIRED_JOBS_MAX}개까지 고를 수 있습니다")
        check(desiredJobs.distinct().size == desiredJobs.size) { "Duplicated desired job: $userId" }
        // 값이 없는 직업·소개는 공개하지 않는다(edit가 공개 여부를 끈다)
        check((hasJob || !jobPublic) && (bio != null || !bioPublic)) { "Public flag without value: $userId" }
        if (socialLinks.distinctBy { it.type }.size != socialLinks.size) {
            throw InvalidInputException("소셜 링크는 종류마다 하나만 넣을 수 있습니다")
        }
        if (links.size > LINKS_MAX) throw InvalidInputException("링크는 ${LINKS_MAX}개까지 넣을 수 있습니다")
        if (links.distinctBy { it.url }.size != links.size) throw InvalidInputException("같은 링크가 두 번 들어 있습니다")
        if (contacts.distinctBy { it.type }.size != contacts.size) {
            throw InvalidInputException("연락처는 종류마다 하나만 넣을 수 있습니다")
        }
    }

    // 직업(지금 상태·현직업·희망 직무·구직 중) 가운데 하나라도 있다
    val hasJob: Boolean
        get() = employmentStatus != null || currentJobs.isNotEmpty() || desiredJobs.isNotEmpty() || jobSeeking

    /**
     * 보낸 칸만 바꾼 프로필(ProfileEdit에서 null인 칸은 그대로 둔다). 선택 칸(realName·bio)은 빈 문자열이면 비우고 소개의 \r\n은 \n으로 바꾼다.
     * 지금 상태는 빈 Optional이면 비운다. 현직업·희망 직무는 주면 통째로 바꾸고(빈 목록이면 모두 지운다), 희망 직무는 조상과 자손을 함께
     * 고르면 자손만 남긴다(deepestOnly, #139). 구직 중은 true·false로 바꾼다(지금 상태가 무엇이든 켤 수 있다, #233).
     * 값이 없는 직업(넷 다 비었음)·소개는 공개 여부도 끈다: 비운 뒤 다시 넣으면 새로 넣은 항목이라 비공개로 시작한다(#33).
     * socialLinks·contacts는 입력 종류를 통째로 바꾸고 연결 종류(GitHub·디스코드)는 그대로 둔다. links는 통째로 바꾼다(빈 목록이면 모두 지운다).
     * imageKey는 job·bio처럼 빈 문자열이면 사진을 지운다
     * @throws InvalidInputException 합친 결과가 규칙에 맞지 않을 때
     */
    @Throws(InvalidInputException::class)
    fun edit(profileEdit: ProfileEdit): Profile {
        profileEdit.contacts?.let(::requireSameVerifiable)
        return applied(profileEdit)
    }

    /**
     * 그 종류 연락처를 인증한 값(Contact.verified, 이메일 #163·전화 #164)으로 바꾼 프로필. 인증됨·비공개로 들어간다
     * (2026-11-11 결정: 지금 연락처의 공개 여부와 관계없이 비공개로 시작하고 사용자가 고치기로 켠다).
     * 인증(Firebase ID 토큰 확인)은 application이 끝내고 값만 넘긴다.
     */
    fun verifyContact(verified: Contact): Profile {
        check(verified.isVerified) { "Unverified ${verified.type} contact" }
        return copy(contacts = (contacts.filter { it.type != verified.type } + verified).sortedBy { it.type })
    }

    // 고치기의 인증 종류 규칙(이메일 #163, 전화 #164): 인증을 거쳐서만 새 값이 된다. 보낸 값이 지금 값과 글자 그대로 같으면 되고(공개 여부만
    // 바꾸기), 빼면 지운다. 다른 값이거나 없던 값을 넣으면 400 EMAIL_CHANGE_REQUIRES_VERIFICATION·PHONE_CHANGE_REQUIRES_VERIFICATION이다
    private fun requireSameVerifiable(entered: List<Contact>) {
        entered.filter { it.type.verifiable }.forEach {
            if (it.value != contact(it.type)?.value) throw ProfileErrors.changeRequiresVerification(it.type, userId)
        }
    }

    // edit와 create가 함께 쓰는 칸 합치기. 넣은 이메일·전화가 지금 값과 같으면 인증 여부를 잇는다(새로 넣은 연락처는 인증 안 됨이다)
    private fun applied(profileEdit: ProfileEdit): Profile {
        val newBio = if (profileEdit.bio == null) bio else trimmedOrNull(profileEdit.bio.replace("\r\n", "\n"))
        return editJobs(profileEdit).copy(
            name = profileEdit.name?.trim() ?: name,
            realName = if (profileEdit.realName == null) realName else trimmedOrNull(profileEdit.realName),
            bio = newBio,
            bioPublic = (profileEdit.bioPublic ?: bioPublic) && newBio != null,
            socialLinks = profileEdit.socialLinks
                ?.let { entered -> (socialLinks.filter { it.type.connected } + entered).sortedBy { it.type } }
                ?: socialLinks,
            links = profileEdit.links ?: links,
            contacts = profileEdit.contacts
                ?.let { entered ->
                    (contacts.filter { it.type.connected } + entered.map(::keepVerification)).sortedBy { it.type }
                }
                ?: contacts,
            imageKey = if (profileEdit.imageKey == null) imageKey else profileEdit.imageKey.ifEmpty { null },
        )
    }

    // 같은 값의 이메일·전화면 지금의 인증 여부를 잇는다
    private fun keepVerification(entered: Contact): Contact {
        val current = contact(entered.type)
        return if (current != null && current.isVerified && current.value == entered.value) {
            entered.copy(isVerified = true)
        } else {
            entered
        }
    }

    // edit의 직업 칸(지금 상태·현직업·희망 직무·구직 중)과 그 공개 여부만 바꾼 프로필
    private fun editJobs(profileEdit: ProfileEdit): Profile {
        val newStatus = if (profileEdit.employmentStatus ==
            null
        ) {
            employmentStatus
        } else {
            profileEdit.employmentStatus.orElse(null)
        }
        val newCurrentJobs = profileEdit.currentJobs ?: currentJobs
        val newDesiredJobs = profileEdit.desiredJobs?.let(::deepestOnly) ?: desiredJobs
        val newJobSeeking = profileEdit.jobSeeking ?: jobSeeking
        val hasNewJob = newStatus != null || newCurrentJobs.isNotEmpty() || newDesiredJobs.isNotEmpty() || newJobSeeking
        return copy(
            employmentStatus = newStatus,
            currentJobs = newCurrentJobs,
            desiredJobs = newDesiredJobs,
            jobSeeking = newJobSeeking,
            jobPublic = (profileEdit.jobPublic ?: jobPublic) && hasNewJob,
        )
    }

    /**
     * 핸들을 바꾼 프로필. 소문자로 바꾼 값이 지금 핸들과 같으면(대소문자만 다른 경우 포함) 그대로 돌려준다.
     * takenByOther는 그 핸들을 다른 사람이 지금 쓰는지로 application이 저장소에서 확인해 넘긴다.
     * @throws InvalidInputException 형식이 틀렸거나(HANDLE_INVALID) 예약어일 때(HANDLE_RESERVED)
     * @throws ConflictException 다른 사람이 쓰고 있을 때(HANDLE_TAKEN)
     */
    @Throws(InvalidInputException::class, ConflictException::class)
    fun changeHandle(handle: String, takenByOther: Boolean): Profile {
        if (HandleRules.normalize(handle) == this.handle) return this
        val newHandle = wellFormedHandle(handle)
        if (takenByOther) throw ProfileErrors.handle(HandleProblem.TAKEN, newHandle)
        return copy(handle = newHandle)
    }

    /**
     * 연결 종류의 소셜 링크를 넣은 프로필. 그 서비스 계정 확인은 application이 끝내고 사용자 이름과 계정 id를 넘긴다.
     * 새로 연결하면 비공개로 시작하고(#33), 같은 계정(externalId)을 다시 연결하면 사용자 이름만 새로 받고 공개 여부는 그대로 둔다.
     * @throws ConflictException 그 종류에 다른 계정이 이미 연결돼 있을 때(SOCIAL_LINK_ALREADY_CONNECTED)
     */
    @Throws(ConflictException::class)
    fun connect(type: SocialLinkType, username: String, externalId: String): Profile {
        val current = socialLink(type)
        if (current != null && current.externalId != externalId) {
            throw ProfileErrors.socialLinkAlreadyConnected(type, userId)
        }
        val connected = SocialLink(type, username, isPublic = current?.isPublic ?: false, externalId = externalId)
        return copy(socialLinks = (socialLinks.filter { it.type != type } + connected).sortedBy { it.type })
    }

    /**
     * 그 종류의 소셜 링크를 지운 프로필(연결 끊기). 그 서비스 쪽 앱 승인은 그대로다.
     * @throws NotFoundException 그 종류가 없을 때
     */
    @Throws(NotFoundException::class)
    fun disconnect(type: SocialLinkType): Profile {
        if (socialLink(type) == null) throw ProfileErrors.socialLinkNotConnected(type, userId)
        return copy(socialLinks = socialLinks.filter { it.type != type })
    }

    /**
     * 그 종류의 소셜 링크를 교환 전 프로필에 보일지 바꾼 프로필(#33). 입력 종류는 edit의 socialLinks로 공개 여부까지 함께 바꾼다.
     * @throws NotFoundException 그 종류가 없을 때
     */
    @Throws(NotFoundException::class)
    fun changeVisibility(type: SocialLinkType, isPublic: Boolean): Profile {
        if (socialLink(type) == null) throw ProfileErrors.socialLinkNotConnected(type, userId)
        return copy(socialLinks = socialLinks.map { if (it.type == type) it.copy(isPublic = isPublic) else it })
    }

    // 그 종류의 소셜 링크(없으면 null)
    fun socialLink(type: SocialLinkType): SocialLink? = socialLinks.firstOrNull { it.type == type }

    /**
     * 그 종류의 연락처를 교환 전 프로필에 보일지 바꾼 프로필(#33, #49). 입력 종류는 edit의 contacts로 공개 여부까지 함께 바꾼다.
     * @throws NotFoundException 그 종류가 없을 때(디스코드는 연결돼 있지 않거나 사용자 이름을 아직 받지 못했을 때)
     */
    @Throws(NotFoundException::class)
    fun changeContactVisibility(type: ContactType, isPublic: Boolean): Profile {
        if (contact(type) == null) throw ProfileErrors.contactNotConnected(type, userId)
        return copy(contacts = contacts.map { if (it.type == type) it.copy(isPublic = isPublic) else it })
    }

    // 그 종류의 연락처(없으면 null)
    fun contact(type: ContactType): Contact? = contacts.firstOrNull { it.type == type }

    // 교환 전에 보이는 모습(GET /v1/profiles/{handle}, #33): 핸들·이름·사진과 공개로 켠 항목만
    fun publicView() = PublicProfile(
        handle = handle,
        name = name,
        imageKey = imageKey,
        employmentStatus = employmentStatus.takeIf { jobPublic },
        currentJobs = currentJobs.takeIf { jobPublic }.orEmpty(),
        desiredJobs = desiredJobs.takeIf { jobPublic }.orEmpty(),
        jobSeeking = jobSeeking && jobPublic,
        bio = bio.takeIf { bioPublic },
        socialLinks = socialLinks.filter { it.isPublic },
        links = links.filter { it.isPublic },
        contacts = contacts.filter { it.isPublic },
    )

    companion object {
        const val NAME_MAX = 30
        const val REAL_NAME_MAX = 30 // profiles.real_name
        const val CURRENT_JOBS_MAX = 5
        const val DESIRED_JOBS_MAX = 5
        const val BIO_MAX = 150
        const val BIO_MAX_LINES = 3
        const val LINKS_MAX = 5

        /**
         * 새 프로필: 핸들을 정하고(소문자, 형식·예약어·사용 중 확인) 나머지 칸은 edit와 같은 규칙으로 정리한다.
         * 이메일·전화만 다르다: 고치기와 달리 인증 없이 넣을 수 있고 인증 안 됨으로 저장한다(#163·#164, 프로필이 있어야 인증할 수 있다).
         * 처음에는 연결한 소셜 링크와 디스코드 연락처가 없다(디스코드는 저장소가 연결된 계정에서 읽어 채운다).
         * handleTakenByOther(그 핸들을 다른 사람이 쓰는지)와 만든 시각은 application이 넘긴다.
         * 형식 오류(400)를 모두 본 뒤 사용 중(409)을 본다: 핸들 형식·예약어, 칸 규칙, 핸들 사용 중 순이다.
         * @throws InvalidInputException 핸들 형식이 틀렸거나(HANDLE_INVALID) 예약어일 때(HANDLE_RESERVED), 칸이 규칙에 맞지 않을 때
         * @throws ConflictException 다른 사람이 그 핸들을 쓰고 있을 때(HANDLE_TAKEN)
         */
        @Throws(InvalidInputException::class, ConflictException::class)
        fun create(
            userId: UserId,
            handle: String,
            handleTakenByOther: Boolean,
            profileEdit: ProfileEdit,
            createdAt: OffsetDateTime,
        ): Profile {
            val profile = Profile(
                userId = userId,
                handle = wellFormedHandle(handle),
                name = profileEdit.name?.trim().orEmpty(),
                realName = null,
                employmentStatus = null,
                currentJobs = emptyList(),
                desiredJobs = emptyList(),
                jobSeeking = false,
                jobPublic = false,
                bio = null,
                bioPublic = false,
                socialLinks = emptyList(),
                links = emptyList(),
                contacts = emptyList(),
                createdAt = createdAt,
            ).applied(profileEdit)
            if (handleTakenByOther) throw ProfileErrors.handle(HandleProblem.TAKEN, profile.handle)
            return profile
        }

        // 새로 정하는 핸들의 형식·예약어: 소문자로 바꿔 확인한 값
        private fun wellFormedHandle(raw: String): String {
            val handle = HandleRules.normalize(raw)
            HandleRules.problemOf(handle)?.let { throw ProfileErrors.handle(it, handle) }
            return handle
        }
    }
}

// 만들기·고치기에서 보낸 칸(Profile.create·edit). null인 칸은 보내지 않은 것이라 그대로 둔다. 선택 칸(realName·bio)에 빈 문자열을 주면 비운다.
// employmentStatus는 빈 Optional이면 비운다. currentJobs·desiredJobs는 application이 조직·직무 분류를 찾아 만든 값이고 주면 통째로 바꾼다.
// jobSeeking(#233)은 공개 여부처럼 불리언이라 null이면 그대로 둔다(만들기에서는 false).
// socialLinks·contacts(입력 종류만)·links는 SocialLink.entered·Contact.entered·ProfileLink.entered로 만든 값이고 주면 통째로 바꾼다.
// 항목의 공개 여부도 보낸 대로 바뀐다. imageKey는 사용자가 보내는 값이 아니라 application이 붙인 사진의 공개 키(빈 문자열이면 지운다)다
data class ProfileEdit(
    val name: String? = null,
    val realName: String? = null,
    val employmentStatus: Optional<EmploymentStatus>? = null,
    val currentJobs: List<CurrentJob>? = null,
    val desiredJobs: List<DesiredJobChoice>? = null,
    val jobSeeking: Boolean? = null,
    val jobPublic: Boolean? = null,
    val bio: String? = null,
    val bioPublic: Boolean? = null,
    val socialLinks: List<SocialLink>? = null,
    val links: List<ProfileLink>? = null,
    val contacts: List<Contact>? = null,
    val imageKey: String? = null,
)

// 교환 전에 보이는 프로필(#33): Profile.publicView가 핸들·이름·사진과 공개로 켠 항목만 골라 만든다. 켜지 않은 직업은 지금 상태가 null,
// 현직업·희망 직무가 빈 목록, 구직 중(#233)이 false이고 켜지 않은 소개는 null이다
data class PublicProfile(
    val handle: String,
    val name: String,
    val imageKey: String?,
    val employmentStatus: EmploymentStatus?,
    val currentJobs: List<CurrentJob>,
    val desiredJobs: List<JobCategoryId>,
    val jobSeeking: Boolean,
    val bio: String?,
    val socialLinks: List<SocialLink>,
    val links: List<ProfileLink>,
    val contacts: List<Contact>,
)
