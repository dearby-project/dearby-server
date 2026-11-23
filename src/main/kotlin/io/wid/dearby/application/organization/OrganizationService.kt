package io.wid.dearby.application.organization

import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.organization.required.OrganizationJobTransfer
import io.wid.dearby.application.organization.required.OrganizationRepository
import io.wid.dearby.application.place.PlaceLocator
import io.wid.dearby.application.upload.AttachedFile
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationAttributes
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationIdentifierSource
import io.wid.dearby.domain.region.Region
import io.wid.dearby.domain.region.Regions
import io.wid.dearby.domain.upload.UploadId
import io.wid.dearby.domain.upload.UploadPurpose
import io.wid.dearby.domain.user.User
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.text.Normalizer
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Optional
import java.util.UUID

// 조직(docs/api/organization.md): 공개 조회와 관리자의 만들기·고치기·지우기·확인·합치기, 사용자가 이름으로 더하는 미확인 조직(#139).
// 다른 도메인(user·profile·project)을 참조하지 않는다(profile과 조직에서 쓸 직급 organizationrank(#231)가 이 서비스를 한 방향으로 부른다).
// 미확인 조직은 공개 조회(get·list·children)에 나오지 않는다(findDetails는 확인 여부를 담아 주고 부르는 쪽이 거른다). 상위 조직은 확인된 조직만이고(Organization.moveUnder) 프로그램은
// 확인된 조직에만 붙으므로(ProgramService) 상위 조직 사슬과 프로그램 응답에도 미확인 조직이 들어가지 않는다.
// 바꾸는 규칙은 Organization의 메서드에 있고 여기서는 불러오기·잠금, 메서드 부르기, 저장과 트랜잭션만 한다(#35).
// 상위 조직은 여러 단계일 수 있다. 하위 조직이 있는 조직의 삭제는 DB 외래 키가 막는다(저장소가 409로 바꾼다).
// 조회 결과의 로고는 보여 줄 로고다: 위쪽 조직들을 한 번에 읽어 넘기면 Organization.displayLogoUrl이 정한다.
// 올린 로고(#130)는 만들기·고치기가 UploadService.attachAndSave로 붙여 그 공개 주소를 logoUrl로 저장한다. 그래서 그 둘에는
// @Transactional을 붙이지 않고 attachAndSave가 트랜잭션을 연다(로고 붙이기는 트랜잭션과 잠금 밖에서 한다)
@Service
class OrganizationService(
    private val organizationRepository: OrganizationRepository,
    private val organizationJobTransfer: OrganizationJobTransfer,
    private val uploadService: UploadService,
    private val authorityService: AuthorityService,
    private val placeLocator: PlaceLocator,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * id로 찾은 조직과 상위 조직 사슬. 미확인 조직은 includeUnverified(운영자)일 때만 찾는다.
     * @throws NotFoundException 없는 조직일 때, 미확인 조직인데 includeUnverified가 아닐 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun get(id: OrganizationId, includeUnverified: Boolean = false): OrganizationDetail {
        val rows = withAncestors(listOf(id))
        val organization = rows[id]?.takeIf { it.verified || includeUnverified } ?: throw notFound(id)
        return withRecords(detail(organization, rows))
    }

    // ids 가운데 있는 조직(확인 여부와 관계없이)과 상위 조직 사슬(최상위부터, 각자 보여 줄 로고). 프로그램 요약의 organization.ancestors(#97,
    // 프로그램은 확인된 조직에만 붙는다)와 프로필의 현직업(#139, 미확인 조직도 확인 여부와 함께 보인다)이 쓴다
    @Transactional(readOnly = true)
    fun findDetails(ids: Collection<OrganizationId>): Map<OrganizationId, OrganizationDetail> {
        if (ids.isEmpty()) return emptyMap()
        val rows = withAncestors(ids)
        return ids.mapNotNull(rows::get).associate { it.id to detail(it, rows) }
    }

    /**
     * 이름 순 목록의 한 쪽(page는 0부터)과 전체 조직 수. 조건(종류 · 학교 갈래 · 최상위, #210)에 맞는 조직만 주고 전체 수도 걸러 센다.
     * query가 있으면 이름 검색(#176): 이름에 그 글자가 든 조직만(대소문자 무시) 이름이 그 글자로 시작하는 조직을 앞에 둔다.
     * 앞뒤 공백을 지우고 가운데 공백은 한 칸으로, 한글은 조합형으로 맞추며, 비면 검색하지 않는다. 띄어 쓴 검색어는 바로 위 상위 이름까지 본다(#212).
     * 검색어에 지역 낱말이 있으면(#228) 그 지역에서 나머지 낱말이 이름에 맞는 조직도 이름이 맞는 조직 뒤에 준다(queryRegionsOf).
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때, query가 100자를 넘을 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true)
    fun list(page: Int, size: Int, filter: OrganizationListFilter): OrganizationPage {
        val offset = offsetOf(page, size)
        val normalizedQuery = filter.query?.let {
            Normalizer.normalize(it, Normalizer.Form.NFC).trim().replace(WHITESPACE, " ")
        }?.takeIf { it.isNotEmpty() }
        if (normalizedQuery != null && normalizedQuery.length > Organization.NAME_MAX_LENGTH) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: q")
        }
        val normalized = filter.copy(query = normalizedQuery, queryRegions = normalizedQuery?.let(::queryRegionsOf))
        return page(organizationRepository.findPage(normalized, offset, size), organizationRepository.count(normalized))
    }

    // 검색어의 지역 낱말(#228): 낱말이 시도 표기면 그 시도, 시군구 이름이거나 시 · 군 · 구를 붙여 시군구 이름이 되면 그 이름을 가진
    // 모든 지역이다(시군구는 저장한 지역에서 찾아 옛 이름 · 원본 그대로의 이름까지 따른다). 지역 낱말이 없으면 null(이름 검색만)
    private fun queryRegionsOf(query: String): QueryRegions? {
        val words = query.split(' ')
        val cityNames = words.associateWith(Regions::cityCandidates)
        val cities = organizationRepository.findRegionsOfCities(cityNames.values.flatten())
        val terms = cityNames.mapValues { (word, names) ->
            cities.filterTo(mutableSetOf()) { it.city in names } +
                setOfNotNull(Regions.provinceOf(word)?.let { Region(it, null) })
        }.filterValues { it.isNotEmpty() }
        if (terms.isEmpty()) return null
        val rest = words.filterNot(terms::containsKey).joinToString(" ").ifEmpty { null }
        return QueryRegions(terms.values.toList(), rest)
    }

    /**
     * 바로 아래 확인된 하위 조직의 이름 순 목록 한 쪽(page는 0부터)과 전체 하위 조직 수.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     * @throws NotFoundException 없는 조직이나 미확인 조직일 때
     */
    @Throws(InvalidInputException::class, NotFoundException::class)
    @Transactional(readOnly = true)
    fun children(id: OrganizationId, page: Int, size: Int): OrganizationPage {
        val offset = offsetOf(page, size)
        if (organizationRepository.findById(id)?.verified != true) throw notFound(id)
        return page(organizationRepository.findChildren(id, offset, size), organizationRepository.countChildren(id))
    }

    /**
     * 조직을 만든다(확인됨). id와 만든 시각은 서버가 정하고 만든 사람은 userId(관리자)다. logoUploadId가 있으면 그 로고
     * (ORGANIZATION_LOGO, userId가 올린 것만)를 붙인다. 종류 · 주소 · 식별 번호 · 연도별 표시(#176)도 함께 저장한다.
     * @throws ConflictException 다른 조직이 같은 식별 번호를 가질 때(IDENTIFIER_TAKEN)
     * @throws InvalidInputException 값이 규칙에 맞지 않을 때, 상위 조직이 없거나 미확인 조직일 때,
     * 로고를 붙이지 못했을 때(UPLOAD_NOT_FOUND·UPLOAD_MISMATCH)
     * @throws UpstreamFailedException 로고를 붙이다 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 로고를 보냈는데 파일 저장소 설정이 없을 때(STORAGE_DISABLED)
     */
    @Throws(
        InvalidInputException::class,
        ConflictException::class,
        UpstreamFailedException::class,
        ServiceUnavailableException::class,
    )
    fun create(userId: UserId, draft: OrganizationDraft): OrganizationDetail {
        val organizationDraft = located(draft, creating = true)
        return uploadService.attachAndSave(userId, uploads(organizationDraft)) { attached ->
            val organization = with(organizationDraft) {
                Organization.create(UUID.randomUUID(), name, null, logoUrl(attached), brandColor, initial)
                    .moveUnder(parentId, parentPath(parentId))
                    .describe(attributesOver(OrganizationAttributes.NONE))
            }
            organizationRepository.create(organization, now(), userId)
            saveRecords(organization.id, organizationDraft)
            withRecords(detail(organization))
        }
    }

    /**
     * 조직의 값을 모두 바꾼다. 조직 행을 잠그고 읽는다. 상위 조직을 고르면 먼저 다른 계층 바꾸기를 기다리게 한 뒤
     * 새 상위 조직의 위쪽 경로를 모아 넘기고, 순환인지는 Organization.moveUnder가 본다.
     * 두 조직을 동시에 서로의 상위로 고쳐도 하나는 순환으로 거절된다. logoUploadId가 있으면 그 로고를 붙인다(만들기와 같다).
     * 바꾸거나 뗀 옛 로고의 공개 파일은 커밋 뒤 저장소에서 지운다(UploadService.discard, 다른 곳이 같은 주소를 쓰면 남긴다).
     * 운영자가 아니면 그 조직에서 organization.edit이 있어야 하고 상위 조직은 바꿀 수 없다(#136).
     * #176의 칸은 보낸 것만 바꾸고(OrganizationDraft), 종류 · 학교 세부 · 식별 번호 · 연도별 표시를 바꾸는 것은 운영자만이다.
     * @throws NotFoundException 없는 조직일 때
     * @throws ForbiddenException organization.edit이 없을 때, 운영자가 아닌데 상위 조직이나 종류 · 식별 번호 · 연도별 표시를 바꿀 때
     * @throws ConflictException 다른 조직이 같은 식별 번호를 가질 때(IDENTIFIER_TAKEN), 미확인 조직 이름이 겹칠 때
     * @throws InvalidInputException 값이 규칙에 맞지 않을 때, 상위 조직이 없거나 미확인 조직일 때, 자기 자신이나 하위 조직을 상위 조직으로 고를 때,
     * 로고를 붙이지 못했을 때(UPLOAD_NOT_FOUND·UPLOAD_MISMATCH)
     * @throws UpstreamFailedException 로고를 붙이다 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 로고를 보냈는데 파일 저장소 설정이 없을 때(STORAGE_DISABLED)
     */
    @Throws(
        NotFoundException::class,
        ForbiddenException::class,
        InvalidInputException::class,
        ConflictException::class,
        UpstreamFailedException::class,
        ServiceUnavailableException::class,
    )
    fun update(user: User, id: OrganizationId, draft: OrganizationDraft): OrganizationDetail {
        authorityService.require(user, Permission.ORGANIZATION_EDIT, Scope.organization(id))
        val organizationDraft = located(draft, creating = false)
        var discarded = emptyList<String>()
        val organizationDetail = uploadService.attachAndSave(user.id, uploads(organizationDraft)) { attached ->
            if (organizationDraft.parentId != null) organizationRepository.lockHierarchy()
            val current = organizationRepository.findForUpdate(id) ?: throw notFound(id)
            if (organizationDraft.parentId != current.parentId) authorityService.requireAdminToMove(user)
            val attributes = organizationDraft.attributesOver(current.attributes)
            if (classifies(organizationDraft, current, attributes)) authorityService.requireAdminToClassify(user)
            val blocked = organizationDraft.autoLogoBlocked ?: current.autoLogo.blocked
            if (blocked != current.autoLogo.blocked) authorityService.requireAdminToClassify(user)
            val organization = with(organizationDraft) {
                current.edit(name, logoUrl(attached), brandColor, initial)
                    .moveUnder(parentId, parentPath(parentId))
                    .describe(attributes)
                    .blockAutoLogo(blocked)
            }
            organizationRepository.update(organization)
            saveRecords(id, organizationDraft)
            // 막기를 풀면 받기 기록을 지워 다음 받기 작업이 다시 받는다
            if (current.autoLogo.blocked && !blocked) organizationRepository.forgetLogoFetch(id)
            discarded = uploadService.discard(current.logoUrls(), organization.logoUrls())
            withRecords(detail(organization))
        }
        uploadService.deleteDiscarded(discarded)
        return organizationDetail
    }

    // 장소 정규화(docs/api/place.md "정규화"): 주소를 보내고 좌표를 비워 보냈으면(만들기는 안 보낸 것도) 주소로 좌표를 찾아 넣는다.
    // 고치기에서 좌표 칸을 안 보낸 옛 본문은 저장한 좌표를 그대로 두므로 찾지 않는다. 바깥 API를 부르므로 트랜잭션 밖에서 부른다
    private fun located(draft: OrganizationDraft, creating: Boolean): OrganizationDraft {
        val address = draft.address?.orElse(null) ?: return draft
        val cleared = draft.coordinates?.isEmpty ?: creating
        if (!cleared) return draft
        val found = placeLocator.coordinatesOf(address.road, address.lot) ?: return draft
        return draft.copy(coordinates = Optional.of(found))
    }

    /**
     * 조직을 지운다. 올린 로고는 지울 대기열에 넣어 다음 하루 작업이 저장소에서 지운다(#167).
     * @throws NotFoundException 없는 조직일 때
     * @throws ConflictException 하위 조직이 있을 때(HAS_CHILDREN), 프로그램이 있을 때(HAS_PROGRAMS),
     * 현직업으로 고른 사람이 있을 때(HAS_CURRENT_JOBS)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun delete(id: OrganizationId) {
        val current = organizationRepository.findForUpdate(id) ?: throw notFound(id)
        if (!organizationRepository.delete(id)) throw notFound(id)
        uploadService.discard(current.logoUrls())
    }

    /**
     * 운영자가 조직을 확인한다(#139). 그때부터 공개 조회에 나오고 상위 조직이 되거나 프로그램을 붙일 수 있다. 이미 확인됐으면 그대로다.
     * @throws NotFoundException 없는 조직일 때
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun verify(id: OrganizationId): OrganizationDetail {
        val current = organizationRepository.findForUpdate(id) ?: throw notFound(id)
        val organization = current.verify()
        if (organization != current) organizationRepository.update(organization)
        return withRecords(detail(organization))
    }

    /**
     * 미확인 조직 sourceId를 targetId에 합친다(#139): 조직별 직업을 옮기고(현직업은 target의 조직으로 보인다) source를 지운다.
     * 둘 다 id 순으로 잠그고 읽는다. 같은 이름의 미확인 조직이 여러 개 생긴 경우(오타·다른 표기)를 운영자가 정리한다.
     * @throws NotFoundException source가 없을 때
     * @throws InvalidInputException target이 없을 때, source가 확인된 조직일 때, 같은 조직일 때
     */
    @Throws(NotFoundException::class, InvalidInputException::class)
    @Transactional
    fun merge(sourceId: OrganizationId, targetId: OrganizationId) {
        // 프로필 저장(조직 행 for share)과 교착하지 않게 두 조직을 id 순으로 잠근다
        val locked = listOf(sourceId, targetId).distinct().sorted().associateWith(organizationRepository::findForUpdate)
        val source = locked[sourceId] ?: throw notFound(sourceId)
        val target = locked[targetId]
            ?: throw InvalidInputException("합칠 조직을 찾을 수 없습니다", "Merge target not found: $targetId")
        source.requireMergeableInto(target)
        organizationJobTransfer.transfer(sourceId, targetId)
        check(organizationRepository.delete(sourceId)) { "Merge source vanished: $sourceId" }
        uploadService.discard(source.logoUrls())
    }

    // 하루 한 번 파기(#22): 탈퇴한 지 30일 지난 계정이 만든 조직의 만든 사람을 비운다. 사용자가 더한 미확인 조직은 다른 사람이 고르고
    // 있을 수 있어 지우지 않는다(#139)
    @Transactional
    fun forgetWithdrawnCreators(at: OffsetDateTime) {
        val forgotten = organizationRepository.forgetCreatorsWithdrawnBefore(at - Retention.WITHDRAWN_CONTENT)
        log.info("Retention organizations: forgot creators of {} organizations", forgotten)
    }

    /**
     * 사용자가 현직업을 고르며 이름으로 더하는 조직(#139). 같은 이름(대소문자 · 앞뒤 공백 무시)의 미확인 조직이 있으면 그것을 다시 쓰고,
     * 없으면 미확인 조직을 만든다(만든 사람 userId). 부르는 쪽의 트랜잭션 안에서 만들어 그쪽이 실패하면 함께 되돌린다.
     * 확인된 조직은 이름으로 찾지 않는다(이름이 같은 확인된 조직이 여럿일 수 있다): 화면이 목록에서 고르게 한다.
     * @throws InvalidInputException 이름이 비었거나 100자를 넘거나 줄바꿈이 있을 때
     */
    @Throws(InvalidInputException::class)
    @Transactional
    fun findOrAddUnverified(name: String, userId: UserId): OrganizationId =
        organizationRepository.findOrCreateUnverified(Organization.unverified(UUID.randomUUID(), name), now(), userId)

    // 고치기가 종류 · 학교 세부 · 식별 번호 · 연도별 표시를 바꾸는지(운영자만, #176). 목록은 순서와 관계없이 비교한다
    private fun classifies(
        draft: OrganizationDraft,
        current: Organization,
        attributes: OrganizationAttributes,
    ): Boolean = attributes.kind != current.attributes.kind ||
        attributes.school != current.attributes.school ||
        (
            draft.identifiers != null &&
                draft.identifiers.toSet() != organizationRepository.findIdentifiers(current.id).toSet()
            ) ||
        (
            draft.designations != null &&
                draft.designations.toSet() != organizationRepository.findDesignations(current.id).toSet()
            )

    // 보낸 목록만 통째로 바꾼다(안 보냈으면 그대로)
    private fun saveRecords(id: OrganizationId, draft: OrganizationDraft) {
        draft.identifiers?.let { organizationRepository.replaceIdentifiers(id, it) }
        draft.designations?.let { organizationRepository.replaceDesignations(id, it) }
    }

    // 조직 상세에만 싣는 식별 번호 · 연도별 표시를 채운다
    private fun withRecords(detail: OrganizationDetail): OrganizationDetail {
        val id = detail.organization.organization.id
        return detail.copy(
            identifiers = organizationRepository.findIdentifiers(id),
            designations = organizationRepository.findDesignations(id),
        )
    }

    // 만들기·고치기 결과: 이 조직은 손에 있으니 그 위쪽만 읽는다
    private fun detail(organization: Organization) =
        detail(organization, withAncestors(listOfNotNull(organization.parentId)))

    // 상위 조직 사슬(최상위부터)과 각자 보여 줄 로고. 사슬의 조직은 자기보다 앞(위)의 조직들로 로고를 정한다
    private fun detail(organization: Organization, rows: Map<OrganizationId, Organization>): OrganizationDetail {
        val ancestors = pathUpFrom(organization.parentId, rows)
        return OrganizationDetail(
            view(organization, ancestors),
            ancestors.mapIndexed { index, ancestor -> view(ancestor, ancestors.take(index)) },
        )
    }

    // 목록 · 하위 조직 목록의 한 쪽: 쪽의 조직마다 하위 조직 수와 기업집단(공정위 기업집단 코드가 있는 조직)인지를 쿼리 하나씩으로 더한다(#210)
    private fun page(organizations: List<Organization>, totalCount: Int): OrganizationPage {
        val ids = organizations.map { it.id }
        return OrganizationPage(
            views(organizations),
            totalCount,
            organizationRepository.countChildrenOf(ids),
            organizationRepository.findIdsWithIdentifier(ids, OrganizationIdentifierSource.FTC_BUSINESS_GROUP_CODE),
        )
    }

    // 목록의 조직마다 위쪽 경로를 한 번에 읽어(재귀 CTE 한 번) 보여 줄 로고를 정한다
    private fun views(organizations: List<Organization>): List<OrganizationView> {
        val rows = withAncestors(organizations.mapNotNull { it.parentId })
        return organizations.map { view(it, pathUpFrom(it.parentId, rows)) }
    }

    private fun view(organization: Organization, ancestors: List<Organization>) = OrganizationView(
        organization,
        organization.displayLogoUrl(ancestors),
        ancestors.map { it.name },
        organization.displayAutoIconUrl(ancestors),
    )

    // 최상위부터 새 상위 조직까지(Organization.moveUnder가 순환과 확인 여부를 본다). 없는 상위 조직이면 빈 목록이고 저장할 때 외래 키가 400으로 막는다
    private fun parentPath(parentId: OrganizationId?): List<Organization> =
        parentId?.let { pathUpFrom(it, withAncestors(listOf(it))) }.orEmpty()

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    // ids 조직과 그 위쪽 조직들을 한 번에 읽어 id로 찾게 둔다
    private fun withAncestors(ids: Collection<OrganizationId>): Map<OrganizationId, Organization> =
        organizationRepository.findWithAncestors(ids).associateBy { it.id }

    // id 조직부터 최상위까지 rows에서 거슬러 올라가 최상위가 앞에 오게 돌려준다(마지막이 id 조직, id가 null이면 빈 목록).
    // 저장된 계층이 어긋나 같은 조직을 다시 만나도 멈춘다
    private fun pathUpFrom(id: OrganizationId?, rows: Map<OrganizationId, Organization>): List<Organization> {
        val path = ArrayDeque<Organization>()
        var nextId = id
        while (nextId != null && path.none { it.id == nextId }) {
            val next = rows[nextId] ?: break
            path.addFirst(next)
            nextId = next.parentId
        }
        return path.toList()
    }

    // 쪽 번호·크기를 확인하고 그 쪽 첫 조직의 위치를 돌려준다(목록·하위 조직 목록 공통)
    private fun offsetOf(page: Int, size: Int): Long {
        if (page < 0) throw InvalidInputException("요청 값이 올바르지 않습니다: page")
        if (size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        return page.toLong() * size
    }

    private fun uploads(organizationDraft: OrganizationDraft) =
        listOfNotNull(organizationDraft.logoUploadId?.let { it to UploadPurpose.ORGANIZATION_LOGO })

    // 올린 로고면 붙인 공개 주소, 아니면 보낸 주소
    private fun OrganizationDraft.logoUrl(attached: Map<UploadId, AttachedFile>) =
        logoUploadId?.let { attached.getValue(it).url } ?: logoUrl

    // 저장소에 있는 이 조직의 로고 파일 주소: 운영자가 올린 로고와 자동 로고 둘
    private fun Organization.logoUrls() = listOf(logoUrl, autoLogo.iconUrl, autoLogo.wideUrl)

    private fun notFound(id: OrganizationId) = NotFoundException("조직을 찾을 수 없습니다", "Organization not found: $id")

    private companion object {
        const val MAX_PAGE_SIZE = 100
        val WHITESPACE = Regex("\\s+")
    }
}
