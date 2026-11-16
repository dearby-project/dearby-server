package io.wid.dearby.application.profile

import io.wid.dearby.application.job.JobCategoryService
import io.wid.dearby.application.organization.OrganizationService
import io.wid.dearby.application.profile.required.ProfileItemReferences
import io.wid.dearby.application.profile.required.ProfileRepository
import io.wid.dearby.application.rank.RankCategoryService
import io.wid.dearby.application.upload.AttachedFile
import io.wid.dearby.application.upload.FileChange
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.job.JobCategoryId
import io.wid.dearby.domain.profile.Contact
import io.wid.dearby.domain.profile.ContactType
import io.wid.dearby.domain.profile.CurrentJob
import io.wid.dearby.domain.profile.DesiredJobChoice
import io.wid.dearby.domain.profile.HandleProblem
import io.wid.dearby.domain.profile.HandleRules
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.profile.ProfileEdit
import io.wid.dearby.domain.profile.ProfileErrors
import io.wid.dearby.domain.profile.SocialLink
import io.wid.dearby.domain.profile.SocialLinkType
import io.wid.dearby.domain.upload.UploadId
import io.wid.dearby.domain.upload.UploadPurpose
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 프로필(docs/api/profile.md): 내 프로필 만들기·고치기(보낸 칸만, 핸들 포함), 소셜 링크 연결·끊기·공개 여부, 연락처 공개 여부, 핸들 사용 가능 확인,
// 핸들로 다른 사람 프로필 찾기. user와 따로 둔 도메인이고 user를 부르지 않는다(user도 이 클래스를 모른다).
// 바꾸는 규칙은 Profile의 메서드에 있고 여기서는 불러오기·잠금, 저장소로 하는 확인(핸들 사용 중)과 시각 넘기기, 메서드 부르기,
// 저장과 트랜잭션만 한다(#35). 고치기는 모두 프로필 행을 잠그고 불러와 같은 프로필의 고치기가 겹치지 않는다.
// 계정이 지워졌는지는 따로 찾지 않는다: 만들 때는 저장소가 사용자 FK 위반을 401로 바꾸고, 탈퇴한 계정의 프로필은 저장소가 찾지 않아
// 보기·고치기는 404다(#22, 그 행은 핸들을 2년 쥔다).
// 처음에는 프로필이 없다. 가입할 때 만들지 않고 사용자가 핸들과 이름을 넣어 만든다(2026-11-09 사용자 결정).
// 핸들을 바꾸면 옛 핸들은 바로 풀린다. 옛 핸들 기록은 두지 않는다(2026-11-09 사용자 결정).
// 사진(#130)은 만들기·고치기가 UploadService.attachAndSave로 붙여 공개 키를 저장한다. 그래서 그 둘에는 @Transactional을 붙이지 않고
// attachAndSave가 트랜잭션을 연다(사진 붙이기는 트랜잭션과 행 잠금 밖에서 한다).
// 직업(#139)은 organization(현직업의 조직, 이름으로 더하는 미확인 조직)과 job(직무 분류), rank(현직업의 직급 분류, #227)를 한 방향으로
// 부른다. 그쪽은 profile을 모른다.
// 이름으로 더하는 미확인 조직은 저장 트랜잭션 안에서 만들어 저장이 실패하면 함께 되돌린다. 응답은 조직 사슬과 분류 이름을 붙인 ProfileView다.
// 명함(card)은 이 클래스를 한 방향으로 불러 담을 항목을 읽고(profileOf), 명함을 쓰기 전에 프로필 행을 잠근다(lockedProfileOf).
// 프로필을 고치면 없어진 항목을 가리키는 명함 항목을 포트 ProfileItemReferences로 지운다(profile은 card를 모른다)
@Service
@Suppress("TooManyFunctions") // 공개 함수 하나가 프로필의 쓰임새 하나다(만들기·고치기·연결·공개 여부·연락처 인증 반영·찾기·파기)
class ProfileService(
    private val profileRepository: ProfileRepository,
    private val profileItemReferences: ProfileItemReferences,
    private val uploadService: UploadService,
    private val organizationService: OrganizationService,
    private val jobCategoryService: JobCategoryService,
    private val rankCategoryService: RankCategoryService,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 내 프로필과 직업을 그릴 값(조직 사슬, 분류 이름).
     * @throws NotFoundException 아직 프로필을 만들지 않았을 때(PROFILE_NOT_FOUND). 탈퇴한 계정이면 같은 404다
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun myProfile(userId: UserId): ProfileView = view(profileRepository.find(userId) ?: throw notFound(userId))

    /**
     * 내 프로필(직업을 그릴 값 없이). 명함이 담을 수 있는 항목을 읽을 때 쓴다.
     * @throws NotFoundException myProfile과 같다
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun profileOf(userId: UserId): Profile = profileRepository.find(userId) ?: throw notFound(userId)

    // 그 사용자의 프로필. 없거나 탈퇴한 계정이면 null. 명함이 건넨 사람 · 받은 사람의 프로필을 읽을 때 쓴다
    @Transactional(readOnly = true)
    fun findProfile(userId: UserId): Profile? = profileRepository.find(userId)

    // 현직업 · 희망 직무를 그릴 값(조직 사슬, 분류 이름). 명함이 받은 사람에게 보일 직업을 고른 뒤 부른다
    @Transactional(readOnly = true)
    fun jobsOf(currentJobs: List<CurrentJob>, desiredJobs: List<JobCategoryId>): ProfileJobsView =
        jobsView(currentJobs, desiredJobs)

    /**
     * 내 프로필 행을 잠그고(select for update) 읽는다. 명함 쓰기가 같은 트랜잭션에서 부른다: 한 주인의 명함 쓰기가 차례로 처리되고,
     * 그 사이 프로필 고치기가 항목을 지우지 못한다.
     * @throws NotFoundException myProfile과 같다
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun lockedProfileOf(userId: UserId): Profile = profileRepository.findForUpdate(userId) ?: throw notFound(userId)

    /**
     * 인증을 마친 연락처(이메일 #163, 전화 #164)로 프로필의 그 종류 연락처를 바꾼다(Profile.verifyContact).
     * 인증 확인(ContactVerificationService)이 같은 트랜잭션에서 부른다.
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND). 탈퇴한 계정이면 같은 404다
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun verifyContact(userId: UserId, verified: Contact): ProfileView =
        view(update(userId) { it.verifyContact(verified) })

    /**
     * 프로필을 처음 만든다(Profile.create). 핸들을 다른 사람이 쓰는지는 여기서 저장소로 확인해 넘기고, 만든 시각이 가입 시각이 된다.
     * 동시에 같은 핸들로 만들면 저장할 때의 유일 키 충돌이 HANDLE_TAKEN이 된다.
     * 디스코드 연락처는 저장소가 연결된 디스코드 계정에서 읽어 채우므로 저장한 뒤 다시 읽어 돌려준다(내 프로필 보기와 같은 모양).
     * imageUploadId가 있으면 그 사진을 붙인다(PROFILE_IMAGE, 이 사용자가 올린 것만). 직업 칸은 resolveJobs가 조직·분류를 찾아 넣는다.
     * @throws AuthenticationFailedException 계정이 지워졌을 때(사용자 FK 위반, 토큰은 1분 동안 남는다)
     * @throws ConflictException 이미 프로필이 있을 때(PROFILE_ALREADY_EXISTS), 다른 사람이 그 핸들을 쓰고 있을 때(HANDLE_TAKEN)
     * @throws InvalidInputException 핸들 형식이 틀렸거나(HANDLE_INVALID) 예약어일 때(HANDLE_RESERVED), 칸이 규칙에 맞지 않을 때,
     * 사진을 붙이지 못했을 때(UPLOAD_NOT_FOUND·UPLOAD_MISMATCH), 없는 조직·직무 분류를 골랐을 때
     * @throws UpstreamFailedException 사진을 붙이다 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 사진을 보냈는데 파일 저장소 설정이 없을 때(STORAGE_DISABLED)
     */
    @Throws(
        AuthenticationFailedException::class,
        ConflictException::class,
        InvalidInputException::class,
        UpstreamFailedException::class,
        ServiceUnavailableException::class,
    )
    fun create(
        userId: UserId,
        handle: String,
        profileEdit: ProfileEdit,
        jobInput: ProfileJobInput,
        imageUploadId: UploadId?,
    ): ProfileView = uploadService.attachAndSave(userId, uploads(imageUploadId)) { attached ->
        if (profileRepository.find(userId) != null) throw ProfileErrors.alreadyExists(userId)
        val edit = resolveJobs(userId, profileEdit, jobInput).copy(
            imageKey = imageUploadId?.let {
                attached.getValue(it).key
            },
        )
        val profile = Profile.create(userId, handle, takenByOther(userId, handle), edit, now())
        profileRepository.create(profile)
        view(checkNotNull(profileRepository.find(userId)) { "Created profile missing: $userId" })
    }

    /**
     * 보낸 칸만 바꾼다: 핸들 밖의 칸은 Profile.edit, 핸들을 보냈으면 Profile.changeHandle. 옛 핸들은 바로 풀려 다른 사람이 쓸 수 있다.
     * 형식 오류(400)를 모두 본 뒤 사용 중(409)을 보도록 칸을 먼저 합친다. 핸들과 다른 칸을 한 트랜잭션에서 바꾸고 바뀐 것이 없으면 쓰지 않는다.
     * image가 null이면 사진은 그대로, 지우기면 떼고, 붙이기면 그 사진(PROFILE_IMAGE, 이 사용자가 올린 것만)으로 바꾼다.
     * 바꾸거나 뗀 옛 사진의 공개 파일은 커밋 뒤 저장소에서 지운다(UploadService.discard, 실패해도 이 요청은 성공이다).
     * @throws NotFoundException 아직 프로필을 만들지 않았을 때(PROFILE_NOT_FOUND). 탈퇴한 계정이면 같은 404다
     * @throws InvalidInputException 핸들 형식이 틀렸거나(HANDLE_INVALID) 예약어일 때(HANDLE_RESERVED), 칸이 규칙에 맞지 않을 때,
     * 사진을 붙이지 못했을 때(UPLOAD_NOT_FOUND·UPLOAD_MISMATCH), 없는 조직·직무 분류를 골랐을 때
     * @throws ConflictException 다른 사람이 그 핸들을 쓰고 있을 때(HANDLE_TAKEN)
     * @throws UpstreamFailedException 사진을 붙이다 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 사진을 보냈는데 파일 저장소 설정이 없을 때(STORAGE_DISABLED)
     */
    @Throws(
        NotFoundException::class,
        InvalidInputException::class,
        ConflictException::class,
        UpstreamFailedException::class,
        ServiceUnavailableException::class,
    )
    fun patch(
        userId: UserId,
        handle: String?,
        profileEdit: ProfileEdit,
        jobInput: ProfileJobInput,
        image: FileChange?,
    ): ProfileView {
        val imageUploadId = (image as? FileChange.Attach)?.uploadId
        var discarded = emptyList<String>()
        val profileView = uploadService.attachAndSave(userId, uploads(imageUploadId)) { attached ->
            view(
                update(userId) { current ->
                    val edit = resolveJobs(userId, profileEdit, jobInput).copy(imageKey = imageKey(image, attached))
                    val edited = current.edit(edit)
                    discarded = uploadService.discard(listOf(current.imageKey), listOf(edited.imageKey))
                    handle?.let { edited.changeHandle(it, takenByOther(userId, it)) } ?: edited
                },
            )
        }
        uploadService.deleteDiscarded(discarded)
        return profileView
    }

    /**
     * 연결 종류의 소셜 링크를 넣는다(Profile.connect). 그 서비스 계정 확인은 부르는 쪽(SocialLinkService)이 트랜잭션 밖에서 끝낸다.
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND)
     * @throws ConflictException 그 종류에 다른 계정이 이미 연결돼 있을 때(SOCIAL_LINK_ALREADY_CONNECTED)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun connectSocialLink(userId: UserId, type: SocialLinkType, username: String, externalId: String): SocialLink {
        val profile = update(userId) { it.connect(type, username, externalId) }
        return checkNotNull(profile.socialLink(type)) { "Connected $type missing" }
    }

    /**
     * 그 종류의 소셜 링크를 끊는다(Profile.disconnect).
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), 그 종류가 연결돼 있지 않을 때
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun disconnectSocialLink(userId: UserId, type: SocialLinkType) {
        update(userId) { it.disconnect(type) }
    }

    /**
     * 그 종류의 소셜 링크를 교환 전 프로필에 보일지 바꾼다(Profile.changeVisibility, #33).
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), 그 종류가 연결돼 있지 않을 때
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun changeSocialLinkVisibility(userId: UserId, type: SocialLinkType, isPublic: Boolean): SocialLink {
        val profile = update(userId) { it.changeVisibility(type, isPublic) }
        return checkNotNull(profile.socialLink(type)) { "Changed $type missing" }
    }

    /**
     * 그 종류의 연락처를 교환 전 프로필에 보일지 바꾼다(Profile.changeContactVisibility, #33). 지금은 디스코드만 이 길로 바꾼다.
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), 그 종류가 없을 때(디스코드가 연결돼 있지 않거나 사용자 이름을 아직 받지 못했을 때)
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun changeContactVisibility(userId: UserId, type: ContactType, isPublic: Boolean): Contact {
        val profile = update(userId) { it.changeContactVisibility(type, isPublic) }
        return checkNotNull(profile.contact(type)) { "Changed $type missing" }
    }

    // 핸들을 쓸 수 있으면 null. 형식·예약어를 먼저 보고, 다른 사람의 지금 핸들이면 TAKEN. 내 지금 핸들은 쓸 수 있다.
    // 프로필이 없어도 부를 수 있다(만들기 화면)
    @Transactional(readOnly = true)
    fun checkHandle(userId: UserId, handle: String): HandleProblem? {
        val normalized = HandleRules.normalize(handle)
        HandleRules.problemOf(normalized)?.let { return it }
        return HandleProblem.TAKEN.takeIf { takenByOther(userId, normalized) }
    }

    /**
     * 지금 그 핸들을 쓰는 프로필.
     * @throws NotFoundException 그 핸들의 프로필이 없을 때(PROFILE_NOT_FOUND): 프로필을 만들지 않았거나 탈퇴했거나
     *   바꾸기 전의 옛 핸들
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun findByHandle(handle: String): Profile = profileByHandle(handle)

    /**
     * 그 핸들의 교환 전 프로필(Profile.publicView, #33): 핸들·이름과 주인이 공개로 켠 항목만.
     * @throws NotFoundException findByHandle과 같다
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun publicProfile(handle: String): PublicProfileView {
        val publicProfile = profileByHandle(handle).publicView()
        return PublicProfileView(publicProfile, jobsView(publicProfile.currentJobs, publicProfile.desiredJobs))
    }

    // 하루 한 번 파기(#22): 탈퇴한 지 30일 지난 계정의 프로필 내용을 지운다. 프로필 행은 핸들을 쥔 채 계정과 함께 2년 남는다.
    // 사진은 키를 비우기 전에 지울 대기열에 넣는다(#167, 하루 작업의 끝에서 저장소에서 지운다)
    @Transactional
    fun destroyWithdrawn(at: OffsetDateTime) {
        uploadService.discard(profileRepository.findWithdrawnImageKeys(at - Retention.WITHDRAWN_CONTENT))
        val destroyed = profileRepository.destroyWithdrawnBefore(at - Retention.WITHDRAWN_CONTENT, at)
        log.info("Retention profiles: destroyed {} profiles", destroyed)
    }

    // 보낸 직업 칸을 ProfileEdit에 넣는다(#139). 형식(조직 id·이름 가운데 하나)과 고른 분류(직무 · 직급)·조직이 있는지를 먼저 본 뒤 이름으로 보낸
    // 조직을 찾거나 미확인 조직으로 만든다(저장 트랜잭션 안이라 뒤에서 실패하면 함께 되돌린다). 개수·겹침 같은 규칙은 Profile이 본다
    private fun resolveJobs(userId: UserId, profileEdit: ProfileEdit, jobInput: ProfileJobInput): ProfileEdit {
        val currentJobs = jobInput.currentJobs
        val categoryIds = currentJobs.orEmpty().mapNotNull { it.jobCategoryId } + jobInput.desiredJobIds.orEmpty()
        val categories = jobCategoryService.findPaths(categoryIds)
        if (!categories.keys.containsAll(categoryIds)) {
            throw InvalidInputException("직무 분류를 찾을 수 없습니다", "Job category not found in $categoryIds")
        }
        val rankIds = currentJobs.orEmpty().mapNotNull { it.rankCategoryId }
        if (!rankCategoryService.findPaths(rankIds).keys.containsAll(rankIds)) {
            throw InvalidInputException("직급 분류를 찾을 수 없습니다", "Rank category not found in $rankIds")
        }
        currentJobs.orEmpty().forEach {
            if ((it.organizationId == null) == (it.organizationName == null)) {
                throw InvalidInputException("현직업의 조직은 organizationId나 organizationName 가운데 하나로 보내 주세요")
            }
        }
        val organizationIds = currentJobs.orEmpty().mapNotNull { it.organizationId }
        if (!organizationService.findDetails(organizationIds).keys.containsAll(organizationIds)) {
            throw InvalidInputException("조직을 찾을 수 없습니다", "Organization not found in $organizationIds")
        }
        return profileEdit.copy(
            employmentStatus = jobInput.employmentStatus,
            currentJobs = currentJobs?.map {
                val organizationId =
                    it.organizationId ?: organizationService.findOrAddUnverified(it.organizationName!!, userId)
                CurrentJob(organizationId, it.jobCategoryId, it.rankCategoryId)
            },
            desiredJobs = jobInput.desiredJobIds?.map { DesiredJobChoice(it, categories.getValue(it).ancestorIds) },
        )
    }

    private fun view(profile: Profile) = ProfileView(profile, jobsView(profile.currentJobs, profile.desiredJobs))

    // 현직업의 조직(상위 조직 사슬·확인 여부)과 고른 분류(직무 · 직급, 조상 사슬)를 한 번씩 읽어 붙인다. 읽는 사이에 합치기로 조직이 사라지는 드문
    // 경우에는 그 현직업을 빼고 그린다(다시 읽으면 합친 조직으로 보인다)
    private fun jobsView(currentJobs: List<CurrentJob>, desiredJobs: List<JobCategoryId>): ProfileJobsView {
        val organizations = organizationService.findDetails(currentJobs.map { it.organizationId })
        val categories = jobCategoryService.findPaths(currentJobs.mapNotNull { it.jobCategoryId } + desiredJobs)
        val ranks = rankCategoryService.findPaths(currentJobs.mapNotNull { it.rankCategoryId })
        return ProfileJobsView(
            currentJobs = currentJobs.mapNotNull { job ->
                organizations[job.organizationId]?.let {
                    CurrentJobView(it, job.jobCategoryId?.let(categories::get), job.rankCategoryId?.let(ranks::get))
                }
            },
            desiredJobs = desiredJobs.mapNotNull(categories::get),
        )
    }

    // 프로필 행을 잠그고 불러와 바꾸기를 적용하고, 바뀌었으면 저장한다(고친 시각은 지금). 저장한 프로필에 더는 없는 항목을 가리키는
    // 명함 항목도 함께 지운다(ProfileItemReferences)
    private fun update(userId: UserId, change: (Profile) -> Profile): Profile {
        val current = profileRepository.findForUpdate(userId) ?: throw notFound(userId)
        val profile = change(current)
        if (profile != current) {
            profileRepository.update(profile, now())
            profileItemReferences.forgetMissing(profile)
        }
        return profile
    }

    private fun profileByHandle(handle: String): Profile {
        val normalized = HandleRules.normalize(handle)
        return profileRepository.findByHandle(normalized)
            ?: throw ProfileErrors.notFound("No profile for handle $normalized")
    }

    // 그 핸들(받은 그대로, 소문자로 바꿔 찾는다)을 다른 사람이 지금 쓰는지
    private fun takenByOther(userId: UserId, handle: String): Boolean {
        val owner = profileRepository.findUserIdByHandle(HandleRules.normalize(handle))
        return owner != null && owner != userId
    }

    private fun notFound(userId: UserId) = ProfileErrors.notFound("No profile for user $userId")

    private fun uploads(imageUploadId: UploadId?) = listOfNotNull(
        imageUploadId?.let {
            it to UploadPurpose.PROFILE_IMAGE
        },
    )

    // ProfileEdit.imageKey: 그대로면 null, 지우기면 빈 문자열, 붙이기면 붙인 공개 키
    private fun imageKey(image: FileChange?, attached: Map<UploadId, AttachedFile>): String? = when (image) {
        null -> null
        FileChange.Remove -> ""
        is FileChange.Attach -> attached.getValue(image.uploadId).key
    }

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)
}
