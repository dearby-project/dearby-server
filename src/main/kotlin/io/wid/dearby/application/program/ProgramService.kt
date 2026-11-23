package io.wid.dearby.application.program

import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.organization.OrganizationDetail
import io.wid.dearby.application.organization.OrganizationService
import io.wid.dearby.application.program.required.ProgramRepository
import io.wid.dearby.application.tag.TagService
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.Program
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.program.ProgramVisibility
import io.wid.dearby.domain.region.Regions
import io.wid.dearby.domain.tag.TagId
import io.wid.dearby.domain.upload.UploadPurpose
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.text.Normalizer
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID

// 프로그램(docs/api/program.md, #94): 공개 조회와 관리자의 만들기·고치기·지우기. organization(여는 조직의 요약)과
// tag(붙인 태그의 이름)를 한 방향으로 부르고 그쪽은 program을 모른다. 바꾸는 규칙은 Program의 메서드에 있고 여기서는
// 불러오기·잠금, 메서드 부르기, 저장과 트랜잭션만 한다(#35). 없는 조직·태그는 DB 외래 키가 막는다(저장소가 400으로 바꾼다).
// 미확인 조직(#139)에는 프로그램을 붙이지 않는다(만들기·고치기에서 없는 조직과 같은 400). 확인은 되돌리지 않으므로 프로그램의 조직은
// 늘 확인된 조직이고, 프로그램 응답의 조직과 상위 조직 사슬에 미확인 조직이 나오지 않는다.
// 조회는 프로그램, 조직, 태그를 차례로 읽으므로 한 시점의 DB를 보게 한다(REPEATABLE_READ): 그 사이에 프로그램을 다른 조직으로
// 옮기고 옛 조직을 지워도 읽은 프로그램의 조직과 태그는 늘 찾는다. 격리 수준은 트랜잭션을 여는 쪽이 정하므로, 다른 서비스가
// 자기 트랜잭션 안에서 이 조회를 부를 때는 그쪽이 REPEATABLE_READ로 열어야 한다.
// 올린 커버·로고(#130)는 만들기·고치기가 UploadService.attachAndSave로 붙여 그 공개 주소를 저장한다. 그래서 그 둘에는
// @Transactional을 붙이지 않고 attachAndSave가 트랜잭션을 연다(붙이기는 트랜잭션과 행 잠금 밖에서 한다)
@Service
@Suppress("TooManyFunctions") // API 하나에 함수 하나다(조회 · 조직 · 지역 · 분야별 목록 · 쓰기)
class ProgramService(
    private val programRepository: ProgramRepository,
    private val organizationService: OrganizationService,
    private val tagService: TagService,
    private val uploadService: UploadService,
    private val authorityService: AuthorityService,
) {

    /**
     * id로 찾은 프로그램.
     * @throws NotFoundException 없는 프로그램일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(id: ProgramId, viewer: User? = null): ProgramView {
        val programView = view(programRepository.findById(id) ?: throw notFound(id))
        if (!opensTo(programView, viewer)) throw notFound(id)
        return programView
    }

    // 그 프로그램이 viewer에게 열리는지(#117): 링크로 열리는 프로그램(ProgramView.viewable)이거나, 숨겼거나 연 사람이 탈퇴했어도
    // 운영자와 그 프로그램을 운영하는 사람(program.edit)에게는 열린다. 그 밖에는 없는 것처럼 404다
    fun opensTo(programView: ProgramView, viewer: User?): Boolean = programView.viewable ||
        authorityService.isAdmin(viewer) ||
        (
            viewer != null &&
                authorityService.allows(viewer, Permission.PROGRAM_EDIT, Scope.program(programView.program.id))
            )

    // ids 가운데 있는 프로그램을 응답 모양(조직 사슬·태그·활동 개수)으로 id로 찾게 둔다. 활동 목록·상세가 쪽마다 한 번 부른다.
    // now는 활동의 모집 상태를 정한 시각과 같게 부르는 쪽이 넘긴다. 없는 id는 빠진다
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun find(ids: Collection<ProgramId>, now: LocalDateTime): Map<ProgramId, ProgramView> =
        views(programRepository.findByIds(ids.distinct()), now).associateBy { it.program.id }

    /**
     * 내가 운영하는 프로그램(#117 개설자 보기): 받은 부여로 program.edit을 가진 프로그램 전부(개설자 포함, 위쪽 조직에서 받은 것도).
     * 운영자의 전체 권한은 넣지 않는다(운영자도 자기 부여만). 이름 순, 쪽 없이 전부다(한 사람이 운영하는 프로그램은 많지 않다)
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun mine(user: User): ProgramPage {
        val ids = authorityService.programIdsGranting(user.id, Permission.PROGRAM_EDIT)
        val programs = views(programRepository.findByIds(ids), seoulNow())
        return ProgramPage(programs, programs.size)
    }

    /**
     * 이름 순 목록의 한 쪽(page는 0부터)과 전체 프로그램 수.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(page: Int, size: Int, filter: ProgramListFilter = ProgramListFilter.PUBLIC): ProgramPage =
        page(ProgramScope.All, filter, offsetOf(page, size), size, seoulNow())

    /**
     * 운영자용 목록(#182): 숨긴 것 · LINK_ONLY · 사용자 프로그램을 더하고 이름으로 거른다. 정렬 · 쪽은 list와 같다.
     * 조건은 정리해 filter로 만든다(q는 NFC로 맞추고 앞뒤 공백을 지우며 비면 검색하지 않는다).
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때, q가 100자를 넘을 때
     */
    @Throws(InvalidInputException::class)
    fun adminFilter(
        includeHidden: Boolean,
        includeLinkOnly: Boolean,
        host: ProgramHostType?,
        query: String?,
    ): ProgramListFilter {
        val normalizedQuery = query?.let {
            Normalizer.normalize(it, Normalizer.Form.NFC).trim()
        }?.takeIf { it.isNotEmpty() }
        if (normalizedQuery != null && normalizedQuery.length > Program.NAME_MAX_LENGTH) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: q")
        }
        return ProgramListFilter(includeHidden, includeLinkOnly, host, normalizedQuery)
    }

    /**
     * 그 조직에 바로 딸린 프로그램의 최근 활동 순 목록 한 쪽과 전체 수, 그 조직의 모든 프로그램의 활동 개수 합.
     * 하위 조직의 프로그램은 넣지 않는다.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     * @throws NotFoundException 없는 조직일 때
     */
    @Throws(InvalidInputException::class, NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun listByOrganization(organizationId: OrganizationId, page: Int, size: Int): ProgramGroupPage {
        val offset = offsetOf(page, size)
        if (!isVerifiedOrganization(organizationId)) {
            throw NotFoundException("조직을 찾을 수 없습니다", "Organization not found or unverified: $organizationId")
        }
        return groupPage(ProgramScope.InOrganization(organizationId), offset, size)
    }

    /**
     * 지역 목록(#106, docs/api/region-field.md): 시 · 도 16곳을 Regions.CODES 순서로, 그 지역의 공개 프로그램 수와 함께.
     * 프로그램이 없는 시 · 도도 싣는다. 시 · 도마다 한 번씩 센다(16번, 규칙은 ProgramScope.InRegion 한 벌)
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun regions(): List<RegionSummary> {
        val now = seoulNow()
        return Regions.CODES.map {
            RegionSummary(it, programRepository.count(ProgramScope.InRegion(it), ProgramListFilter.PUBLIC, now))
        }
    }

    /**
     * 시 · 도 하나와 그 공개 프로그램 수. code는 NFC로 맞춘 뒤 Regions.CODES와 글자 그대로 견준다.
     * @throws NotFoundException 없는 시 · 도 코드일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun region(code: String): RegionSummary {
        val regionCode = regionCodeOf(code)
        return RegionSummary(
            regionCode,
            programRepository.count(ProgramScope.InRegion(regionCode), ProgramListFilter.PUBLIC, seoulNow()),
        )
    }

    /**
     * 그 시 · 도에 공개 목록의 활동이 있는 프로그램의 최근 활동 순 목록 한 쪽과 전체 수, 그 시 · 도 활동의 개수 합.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     * @throws NotFoundException 없는 시 · 도 코드일 때
     */
    @Throws(InvalidInputException::class, NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun listByRegion(code: String, page: Int, size: Int): ProgramGroupPage {
        val offset = offsetOf(page, size)
        return groupPage(ProgramScope.InRegion(regionCodeOf(code)), offset, size)
    }

    /**
     * 분야 목록(#106): 분야는 태그다. 필터 구성(#98) 전이라 모든 태그를 붙인 공개 프로그램이 많은 순(같으면 이름 순)으로 싣는다.
     * 프로그램이 없는 태그도 싣는다
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun fields(): List<FieldSummary> {
        val counts = programRepository.countByTag()
        return tagService.all().map { FieldSummary(it, counts[it.id] ?: 0) }.sortedByDescending { it.programCount }
    }

    /**
     * 발견의 분야 칩(docs/api/discover.md "분야"): 그 분야로 거른 발견 목록이 비지 않는 태그만(2026-11-24부터 지난 시리즈만 있는 분야도).
     * programCount는 그 목록의 줄 수(지난 시리즈 포함), recruitingProgramCount는 그 가운데 모집 중이거나 모집 예정인 프로그램 수다.
     * 순서는 recruitingProgramCount가 많은 순, 같으면 programCount가 많은 순, 같으면 이름 순(tagService.all()의 순서)
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun recruitingFields(): List<FieldSummary> {
        val counts = programRepository.countDiscoverByTag(seoulNow())
        return tagService.all()
            .mapNotNull { tag -> counts[tag.id]?.let { FieldSummary(tag, it.listed, it.recruiting) } }
            .sortedWith(BY_RECRUITING_THEN_LISTED)
    }

    /**
     * 발견의 조직(docs/api/discover.md "조직"): 공개 프로그램의 모집 중이거나 모집 예정인 활동이 있는 조직을 그 활동이 많은 순으로 한 쪽과
     * 그런 조직의 전체 수. tagId가 있으면 그 분야의 프로그램만 센다. 프로그램을 바로 여는 조직만이다(상위 조직에 합치지 않는다)
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun recruitingOrganizations(tagId: TagId?, page: Int, size: Int): RecruitingOrganizationPage {
        val offset = offsetOf(page, size)
        val now = seoulNow()
        val rows = programRepository.findRecruitingOrganizations(tagId, now, offset, size)
        val details = organizationService.findDetails(rows.map { it.organizationId })
        return RecruitingOrganizationPage(
            rows.mapNotNull { row ->
                details[row.organizationId]?.let {
                    RecruitingOrganizationView(it.organization, row.activityCount, row.programCount)
                }
            },
            programRepository.countRecruitingOrganizations(tagId, now),
        )
    }

    /**
     * 분야(태그) 하나와 그 태그를 붙인 공개 프로그램 수.
     * @throws NotFoundException 없는 태그일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun field(id: TagId): FieldSummary =
        FieldSummary(tagOf(id), programRepository.count(ProgramScope.InField(id), ProgramListFilter.PUBLIC, seoulNow()))

    /**
     * 그 태그를 붙인 공개 프로그램의 최근 활동 순 목록 한 쪽과 전체 수, 그 프로그램들의 활동 개수 합.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     * @throws NotFoundException 없는 태그일 때
     */
    @Throws(InvalidInputException::class, NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun listByField(id: TagId, page: Int, size: Int): ProgramGroupPage {
        val offset = offsetOf(page, size)
        tagOf(id)
        return groupPage(ProgramScope.InField(id), offset, size)
    }

    /**
     * 프로그램을 만든다. id와 만든 시각은 서버가 정한다. 커버·로고를 업로드 id로 보냈으면 그 파일(PROGRAM_COVER·PROGRAM_LOGO,
     * user가 올린 것만)을 붙인다. 운영자가 아니면 그 조직에서 program.create가 있어야 하고, 만든 사람은 이 프로그램의 개설자
     * 역할을 받는다(#136). 운영자가 만든 프로그램에는 개설자가 없다(운영자가 관리한다).
     * @throws ForbiddenException program.create가 없을 때
     * @throws InvalidInputException 값이 규칙에 맞지 않을 때, 조직(확인된 조직)이나 태그가 없을 때, 같은 업로드 id를 두 칸에 넣었을 때,
     * 파일을 붙이지 못했을 때(UPLOAD_NOT_FOUND·UPLOAD_MISMATCH)
     * @throws ConflictException 그 조직에 같은 이름의 프로그램이 있을 때(PROGRAM_NAME_TAKEN)
     * @throws UpstreamFailedException 파일을 붙이다 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 업로드 id를 보냈는데 파일 저장소 설정이 없을 때(STORAGE_DISABLED)
     */
    @Throws(
        ForbiddenException::class,
        InvalidInputException::class,
        ConflictException::class,
        UpstreamFailedException::class,
        ServiceUnavailableException::class,
    )
    fun create(user: User, programDraft: ProgramDraft): ProgramView {
        val organizationId = programDraft.organizationId
        if (organizationId != null) {
            authorityService.requireToCreateIn(user, Permission.PROGRAM_CREATE, Scope.organization(organizationId))
        } else if (user.id !in programRepository.findOpeners(listOf(user.id))) {
            // 사용자가 여는 프로그램(#117)은 로그인한 누구나 연다. host가 프로필이라 프로필이 있어야 한다
            throw ConflictException("프로필을 먼저 만들어 주세요", "Profile required to open: ${user.id}", "PROFILE_REQUIRED")
        }
        requireUploadedImages(user, programDraft, null)
        return uploadService.attachAndSave(user.id, uploads(programDraft)) { attached ->
            val program = with(programDraft) {
                Program.create(
                    UUID.randomUUID(),
                    organizationId,
                    name,
                    kind,
                    description,
                    brandColor,
                    cover?.toImage(attached),
                    logo?.toImage(attached),
                    websiteUrl,
                    tagIds,
                ).copy(
                    openedBy = if (organizationId == null) user.id else null,
                    visibility = visibility ?: defaultVisibility(organizationId),
                    intro = intro,
                )
            }
            program.organizationId?.let(::requireVerifiedOrganization)
            programRepository.create(program, now())
            authorityService.grantFounderIfMember(user, Scope.program(program.id))
            view(program)
        }
    }

    /**
     * 프로그램의 값을 모두 바꾼다. 프로그램 행을 잠그고 읽으므로 동시에 고쳐도 차례로 저장된다. 커버·로고는 만들기와 같다.
     * 운영자가 아니면 program.edit이 있어야 하고 다른 조직으로 옮길 수 없다(#136).
     * 바꾸거나 뗀 옛 커버·로고의 공개 파일은 커밋 뒤 저장소에서 지운다(UploadService.discard, 다른 곳이 같은 주소를 쓰면 남긴다).
     * @throws NotFoundException 없는 프로그램일 때
     * @throws InvalidInputException 만들기와 같다
     * @throws ConflictException 그 조직에 같은 이름의 다른 프로그램이 있을 때(PROGRAM_NAME_TAKEN)
     * @throws UpstreamFailedException 파일을 붙이다 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 업로드 id를 보냈는데 파일 저장소 설정이 없을 때(STORAGE_DISABLED)
     */
    @Throws(
        NotFoundException::class,
        ForbiddenException::class,
        InvalidInputException::class,
        ConflictException::class,
        UpstreamFailedException::class,
        ServiceUnavailableException::class,
    )
    fun update(user: User, id: ProgramId, programDraft: ProgramDraft): ProgramView {
        authorityService.require(user, Permission.PROGRAM_EDIT, Scope.program(id))
        var discarded = emptyList<String>()
        val programView = uploadService.attachAndSave(user.id, uploads(programDraft)) { attached ->
            val current = programRepository.findForUpdate(id) ?: throw notFound(id)
            if (programDraft.organizationId != current.organizationId) authorityService.requireAdminToMove(user)
            requireUploadedImages(user, programDraft, current)
            val program = with(programDraft) {
                current.edit(
                    organizationId,
                    name,
                    kind,
                    description,
                    brandColor,
                    cover?.toImage(attached),
                    logo?.toImage(attached),
                    websiteUrl,
                    tagIds,
                    visibility ?: current.visibility,
                    intro,
                )
            }
            program.organizationId?.let(::requireVerifiedOrganization)
            programRepository.update(program, now())
            discarded = uploadService.discard(current.imageUrls(), program.imageUrls())
            view(program)
        }
        uploadService.deleteDiscarded(discarded)
        return programView
    }

    /**
     * 프로그램을 지운다. 붙인 태그도 함께 지워진다(태그 사전의 태그는 남는다). 올린 커버·로고는 지울 대기열에 넣어
     * 다음 하루 작업이 저장소에서 지운다(#167). 운영자나 개설자(이 프로그램이나 위쪽 범위의 개설자 역할)만 지운다(#136).
     * @throws NotFoundException 없는 프로그램일 때
     * @throws ForbiddenException 운영자도 개설자도 아닐 때
     * @throws ConflictException 이 프로그램에 활동이 있을 때(HAS_ACTIVITIES)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class)
    @Transactional
    fun delete(user: User, id: ProgramId) {
        authorityService.requireFounder(user, Scope.program(id))
        val current = programRepository.findForUpdate(id) ?: throw notFound(id)
        if (!programRepository.delete(id)) throw notFound(id)
        uploadService.discard(current.imageUrls())
    }

    /**
     * 운영자가 숨기거나(hidden) 숨김을 푼다(#117). 숨긴 프로그램은 공개 조회 어디에도 나오지 않는다(개설자의 내 프로그램과 운영자에게는 보인다).
     * @throws NotFoundException 없는 프로그램일 때
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun setHidden(id: ProgramId, hidden: Boolean): ProgramView {
        val current = programRepository.findForUpdate(id) ?: throw notFound(id)
        val program = if (hidden) current.hide(now()) else current.unhide()
        if (program != current) programRepository.update(program, now())
        return view(program)
    }

    // 운영자가 아니면 커버 · 로고를 임의 주소가 아니라 올린 파일(업로드 id)로만 받는다(program.md "뒤 이슈": 사용자가 올리는 이미지).
    // 고치기에서 지금 저장된 주소를 그대로 보내는 것은 된다(받은 응답을 그대로 보내는 고치기)
    private fun requireUploadedImages(user: User, programDraft: ProgramDraft, current: Program?) {
        if (authorityService.isAdmin(user)) return
        listOf(
            Triple(programDraft.cover, current?.cover, "cover"),
            Triple(programDraft.logo, current?.logo, "logo"),
        ).forEach { (draft, kept, field) ->
            if (draft?.url != null && draft.url != kept?.url) {
                throw InvalidInputException("요청 값이 올바르지 않습니다: $field.url", "Image url by non-admin ${user.id}")
            }
        }
    }

    private fun defaultVisibility(organizationId: OrganizationId?) =
        if (organizationId == null) ProgramVisibility.LINK_ONLY else ProgramVisibility.PUBLIC

    private fun Program.imageUrls() = listOf(cover?.url, logo?.url)

    // 프로그램을 붙일 조직은 확인된 조직이어야 한다(#139). 미확인 조직은 없는 조직과 같은 400이다(공개 조회에서 없는 조직처럼 보인다).
    // 찾은 뒤 지워지는 경우는 저장할 때 외래 키가 막는다
    private fun requireVerifiedOrganization(organizationId: OrganizationId) {
        if (!isVerifiedOrganization(organizationId)) {
            throw InvalidInputException("조직을 찾을 수 없습니다", "Organization not found or unverified: $organizationId")
        }
    }

    // 조직별 목록과 프로그램을 붙일 조직은 확인된 조직만이다(미확인 조직은 공개 조회에서 없는 조직처럼 보인다, #139)
    private fun isVerifiedOrganization(organizationId: OrganizationId) =
        organizationService.findDetails(listOf(organizationId))[organizationId]?.organization?.organization?.verified ==
            true

    private fun uploads(programDraft: ProgramDraft) = listOfNotNull(
        programDraft.cover?.uploadId?.let { it to UploadPurpose.PROGRAM_COVER },
        programDraft.logo?.uploadId?.let { it to UploadPurpose.PROGRAM_LOGO },
    )

    private fun page(scope: ProgramScope, filter: ProgramListFilter, offset: Long, size: Int, now: LocalDateTime) =
        ProgramPage(
            views(programRepository.findPage(scope, filter, now, offset, size), now),
            programRepository.count(scope, filter, now),
        )

    // 조직 · 지역 · 분야 화면의 목록(공개 프로그램만)과 활동 개수 합
    private fun groupPage(scope: ProgramScope, offset: Long, size: Int): ProgramGroupPage {
        val now = seoulNow()
        return ProgramGroupPage(
            page(scope, ProgramListFilter.PUBLIC, offset, size, now),
            programRepository.countActivities(scope, now),
        )
    }

    // 경로의 시 · 도 코드: NFC로 맞춘 정식 약칭만 받는다(정식 이름 · 옛 이름은 404, 목록 조건 region과 다르다)
    private fun regionCodeOf(code: String): String =
        Normalizer.normalize(code, Normalizer.Form.NFC).takeIf(Regions.CODES::contains)
            ?: throw NotFoundException("지역을 찾을 수 없습니다", "Region not found: $code")

    private fun tagOf(id: TagId) =
        tagService.find(listOf(id))[id] ?: throw NotFoundException("분야를 찾을 수 없습니다", "Field (tag) not found: $id")

    private fun view(program: Program) = views(listOf(program), seoulNow()).single()

    // 목록의 프로그램마다 조직(상위 조직 사슬 포함), 태그 이름, 활동 개수를 한 번씩 읽어 붙인다. 조직과 태그는 외래 키가 있어 늘 찾는다
    // (만들기·고치기는 방금 쓴 행의 외래 키가 그 조직·태그를 잡고 있다)
    private fun views(programs: List<Program>, now: LocalDateTime): List<ProgramView> {
        if (programs.isEmpty()) return emptyList()
        val organizations = organizationService.findDetails(programs.mapNotNull { it.organizationId })
        val openers = programRepository.findOpeners(programs.mapNotNull { it.openedBy })
        val tags = tagService.find(programs.flatMap { it.tagIds })
        val stats = programRepository.findActivityStats(programs.map { it.id }, now)
        return programs.map { program ->
            val organization = program.organizationId?.let(organizations::getValue)
            ProgramView(
                program,
                organization,
                organization?.let(::organizationHost) ?: program.openedBy?.let(openers::get)?.let(::userHost),
                program.tagIds.map(tags::getValue),
                stats[program.id] ?: ProgramActivityStats.NONE,
            )
        }
    }

    private fun organizationHost(detail: OrganizationDetail) = with(detail.organization) {
        ProgramHost(
            HostType.ORGANIZATION,
            organization.id,
            organization.name,
            logoUrl,
            organization.brandColor,
            organization.initial,
            null,
        )
    }

    private fun userHost(opener: ProgramOpener) = ProgramHost(
        HostType.USER,
        null,
        opener.name,
        uploadService.publicUrl(opener.imageKey),
        null,
        String(Character.toChars(opener.name.codePointAt(0))),
        opener.handle,
    )

    // 쪽 번호·크기를 확인하고 그 쪽 첫 프로그램의 위치를 돌려준다(목록·조직별 목록 공통)
    private fun offsetOf(page: Int, size: Int): Long {
        if (page < 0) throw InvalidInputException("요청 값이 올바르지 않습니다: page")
        if (size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        return page.toLong() * size
    }

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    // 활동 개수의 기준 시각: 서울 벽시계 시각을 분까지(docs/api/activity.md "모집 상태")
    private fun seoulNow() = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)

    private fun notFound(id: ProgramId) = NotFoundException("프로그램을 찾을 수 없습니다", "Program not found: $id")

    private companion object {
        const val MAX_PAGE_SIZE = 100
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

        // 발견의 분야 칩 순서: 모집 중 · 예정인 프로그램이 많은 순, 같으면 발견 목록 줄 수가 많은 순(정렬이 안정적이라 그다음은 이름 순)
        val BY_RECRUITING_THEN_LISTED: Comparator<FieldSummary> =
            compareByDescending<FieldSummary> { it.recruitingProgramCount }.thenByDescending { it.programCount }
    }
}
