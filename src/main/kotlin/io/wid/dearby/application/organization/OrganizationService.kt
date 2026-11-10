package io.wid.dearby.application.organization

import io.wid.dearby.application.organization.required.OrganizationRepository
import io.wid.dearby.application.upload.AttachedFile
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.upload.UploadId
import io.wid.dearby.domain.upload.UploadPurpose
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 조직(docs/api/organization.md): 공개 조회와 관리자의 만들기·고치기·지우기. 다른 도메인(user·profile·project)을 참조하지 않는다.
// 바꾸는 규칙은 Organization의 메서드에 있고 여기서는 불러오기·잠금, 메서드 부르기, 저장과 트랜잭션만 한다(#35).
// 상위 조직은 여러 단계일 수 있다. 하위 조직이 있는 조직의 삭제는 DB 외래 키가 막는다(저장소가 409로 바꾼다).
// 조회 결과의 로고는 보여 줄 로고다: 위쪽 조직들을 한 번에 읽어 넘기면 Organization.displayLogoUrl이 정한다.
// 올린 로고(#130)는 만들기·고치기가 UploadService.attachAndSave로 붙여 그 공개 주소를 logoUrl로 저장한다. 그래서 그 둘에는
// @Transactional을 붙이지 않고 attachAndSave가 트랜잭션을 연다(로고 붙이기는 트랜잭션과 잠금 밖에서 한다)
@Service
class OrganizationService(
    private val organizationRepository: OrganizationRepository,
    private val uploadService: UploadService,
) {

    /**
     * id로 찾은 조직과 상위 조직 사슬.
     * @throws NotFoundException 없는 조직일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun get(id: OrganizationId): OrganizationDetail {
        val rows = withAncestors(listOf(id))
        return detail(rows[id] ?: throw notFound(id), rows)
    }

    // ids 가운데 있는 조직을 보여 줄 로고와 함께 id로 찾게 둔다(조직에 딸린 것을 가진 도메인이 조직 요약을 채울 때 쓴다).
    // 위쪽 조직까지 한 번에 읽는다. 없는 id는 빠진다
    @Transactional(readOnly = true)
    fun find(ids: Collection<OrganizationId>): Map<OrganizationId, OrganizationView> {
        if (ids.isEmpty()) return emptyMap()
        val rows = withAncestors(ids)
        return ids.mapNotNull(rows::get).associate { it.id to view(it, pathUpFrom(it.parentId, rows)) }
    }

    // find와 같고 상위 조직 사슬(최상위부터, 각자 보여 줄 로고)까지 담는다(프로그램 요약의 organization.ancestors, #97)
    @Transactional(readOnly = true)
    fun findDetails(ids: Collection<OrganizationId>): Map<OrganizationId, OrganizationDetail> {
        if (ids.isEmpty()) return emptyMap()
        val rows = withAncestors(ids)
        return ids.mapNotNull(rows::get).associate { it.id to detail(it, rows) }
    }

    /**
     * 이름 순 목록의 한 쪽(page는 0부터)과 전체 조직 수.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true)
    fun list(page: Int, size: Int): OrganizationPage {
        val organizations = organizationRepository.findPage(offsetOf(page, size), size)
        return OrganizationPage(views(organizations), organizationRepository.count())
    }

    /**
     * 바로 아래 하위 조직의 이름 순 목록 한 쪽(page는 0부터)과 전체 하위 조직 수.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     * @throws NotFoundException 없는 조직일 때
     */
    @Throws(InvalidInputException::class, NotFoundException::class)
    @Transactional(readOnly = true)
    fun children(id: OrganizationId, page: Int, size: Int): OrganizationPage {
        val offset = offsetOf(page, size)
        if (organizationRepository.findById(id) == null) throw notFound(id)
        val children = organizationRepository.findChildren(id, offset, size)
        return OrganizationPage(views(children), organizationRepository.countChildren(id))
    }

    /**
     * 조직을 만든다. id와 만든 시각은 서버가 정한다. logoUploadId가 있으면 그 로고(ORGANIZATION_LOGO, userId가 올린 것만)를 붙인다.
     * @throws InvalidInputException 값이 규칙에 맞지 않을 때, 상위 조직이 없을 때, 로고를 붙이지 못했을 때(UPLOAD_NOT_FOUND·UPLOAD_MISMATCH)
     * @throws UpstreamFailedException 로고를 붙이다 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 로고를 보냈는데 파일 저장소 설정이 없을 때(STORAGE_DISABLED)
     */
    @Throws(InvalidInputException::class, UpstreamFailedException::class, ServiceUnavailableException::class)
    fun create(userId: UserId, organizationDraft: OrganizationDraft): OrganizationDetail =
        uploadService.attachAndSave(userId, uploads(organizationDraft)) { attached ->
            val organization = with(organizationDraft) {
                Organization.create(UUID.randomUUID(), name, parentId, logoUrl(attached), brandColor, initial)
            }
            organizationRepository.create(organization, OffsetDateTime.now(ZoneOffset.UTC))
            detail(organization)
        }

    /**
     * 조직의 값을 모두 바꾼다. 조직 행을 잠그고 읽는다. 상위 조직을 고르면 먼저 다른 계층 바꾸기를 기다리게 한 뒤
     * 새 상위 조직의 위쪽 경로를 모아 넘기고, 순환인지는 Organization.moveUnder가 본다.
     * 두 조직을 동시에 서로의 상위로 고쳐도 하나는 순환으로 거절된다. logoUploadId가 있으면 그 로고를 붙인다(만들기와 같다).
     * 바뀐 옛 로고의 공개 파일은 저장소에 남는다(삭제 권한이 없다).
     * @throws NotFoundException 없는 조직일 때
     * @throws InvalidInputException 값이 규칙에 맞지 않을 때, 상위 조직이 없을 때, 자기 자신이나 하위 조직을 상위 조직으로 고를 때,
     * 로고를 붙이지 못했을 때(UPLOAD_NOT_FOUND·UPLOAD_MISMATCH)
     * @throws UpstreamFailedException 로고를 붙이다 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 로고를 보냈는데 파일 저장소 설정이 없을 때(STORAGE_DISABLED)
     */
    @Throws(
        NotFoundException::class,
        InvalidInputException::class,
        UpstreamFailedException::class,
        ServiceUnavailableException::class,
    )
    fun update(userId: UserId, id: OrganizationId, organizationDraft: OrganizationDraft): OrganizationDetail =
        uploadService.attachAndSave(userId, uploads(organizationDraft)) { attached ->
            if (organizationDraft.parentId != null) organizationRepository.lockHierarchy()
            val current = organizationRepository.findForUpdate(id) ?: throw notFound(id)
            val parentPath = organizationDraft.parentId?.let {
                pathUpFrom(it, withAncestors(listOf(it)))
            }.orEmpty().map { it.id }
            val organization = with(organizationDraft) {
                current.edit(name, logoUrl(attached), brandColor, initial).moveUnder(parentId, parentPath)
            }
            organizationRepository.update(organization)
            detail(organization)
        }

    /**
     * 조직을 지운다.
     * @throws NotFoundException 없는 조직일 때
     * @throws ConflictException 하위 조직이 있을 때(HAS_CHILDREN)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun delete(id: OrganizationId) {
        if (!organizationRepository.delete(id)) throw notFound(id)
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

    // 목록의 조직마다 위쪽 경로를 한 번에 읽어(재귀 CTE 한 번) 보여 줄 로고를 정한다
    private fun views(organizations: List<Organization>): List<OrganizationView> {
        val rows = withAncestors(organizations.mapNotNull { it.parentId })
        return organizations.map { view(it, pathUpFrom(it.parentId, rows)) }
    }

    private fun view(organization: Organization, ancestors: List<Organization>) =
        OrganizationView(organization, organization.displayLogoUrl(ancestors))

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

    private fun notFound(id: OrganizationId) = NotFoundException("조직을 찾을 수 없습니다", "Organization not found: $id")

    private companion object {
        const val MAX_PAGE_SIZE = 100
    }
}
