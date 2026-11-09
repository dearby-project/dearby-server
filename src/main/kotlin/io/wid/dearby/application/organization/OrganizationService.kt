package io.wid.dearby.application.organization

import io.wid.dearby.application.organization.required.OrganizationRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 조직(docs/api/organization.md): 공개 조회와 관리자의 만들기·고치기·지우기. 다른 도메인(user·profile·project)을 참조하지 않는다.
// 바꾸는 규칙은 Organization의 메서드에 있고 여기서는 불러오기·잠금, 메서드 부르기, 저장과 트랜잭션만 한다(#35).
// 상위 조직은 여러 단계일 수 있다. 하위 조직이 있는 조직의 삭제는 DB 외래 키가 막는다(저장소가 409로 바꾼다).
// 조회 결과의 로고는 보여 줄 로고다: 로고가 없는 조직은 가장 가까운 상위 조직의 로고를 쓴다
@Service
class OrganizationService(private val organizationRepository: OrganizationRepository) {

    /**
     * id로 찾은 조직과 상위 조직 사슬.
     * @throws NotFoundException 없는 조직일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun get(id: OrganizationId): OrganizationDetail = detail(organizationRepository.findById(id) ?: throw notFound(id))

    /**
     * 이름 순 목록의 한 쪽(page는 0부터)과 전체 조직 수.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true)
    fun list(page: Int, size: Int): OrganizationPage {
        val organizations = organizationRepository.findPage(offsetOf(page, size), size)
        return OrganizationPage(withLogos(organizations), organizationRepository.count())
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
        return OrganizationPage(withLogos(children), organizationRepository.countChildren(id))
    }

    /**
     * 조직을 만든다. id와 만든 시각은 서버가 정한다.
     * @throws InvalidInputException 값이 규칙에 맞지 않을 때, 상위 조직이 없을 때
     */
    @Throws(InvalidInputException::class)
    @Transactional
    fun create(organizationDraft: OrganizationDraft): OrganizationDetail {
        val organization = with(organizationDraft) {
            Organization.create(UUID.randomUUID(), name, parentId, logoUrl, brandColor, initial)
        }
        organizationRepository.create(organization, OffsetDateTime.now(ZoneOffset.UTC))
        return detail(organization)
    }

    /**
     * 조직의 값을 모두 바꾼다. 조직 행을 잠그고 읽는다. 상위 조직을 고르면 먼저 다른 계층 바꾸기를 기다리게 한 뒤
     * 새 상위 조직의 위쪽 경로를 모아 넘기고, 순환인지는 Organization.moveUnder가 본다.
     * 두 조직을 동시에 서로의 상위로 고쳐도 하나는 순환으로 거절된다.
     * @throws NotFoundException 없는 조직일 때
     * @throws InvalidInputException 값이 규칙에 맞지 않을 때, 상위 조직이 없을 때, 자기 자신이나 하위 조직을 상위 조직으로 고를 때
     */
    @Throws(NotFoundException::class, InvalidInputException::class)
    @Transactional
    fun update(id: OrganizationId, organizationDraft: OrganizationDraft): OrganizationDetail {
        if (organizationDraft.parentId != null) organizationRepository.lockHierarchy()
        val current = organizationRepository.findForUpdate(id) ?: throw notFound(id)
        val parentPath = organizationDraft.parentId?.let(::chainUpTo).orEmpty().map { it.id }
        val organization = with(organizationDraft) {
            current.edit(name, logoUrl, brandColor, initial).moveUnder(parentId, parentPath)
        }
        organizationRepository.update(organization)
        return detail(organization)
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

    // 상위 조직 사슬 뒤에 이 조직을 붙여 로고를 한 번에 찾는다
    private fun detail(organization: Organization): OrganizationDetail {
        val chain = withLogos(organization.parentId?.let(::chainUpTo).orEmpty() + organization)
        return OrganizationDetail(chain.last(), chain.dropLast(1))
    }

    // 로고가 없는 조직은 가장 가까운 상위 조직의 로고를 보여 준다(시안 ⑥·⑦의 로고 계승)
    private fun withLogos(organizations: List<Organization>): List<OrganizationView> {
        val logoUrls = organizationRepository.findLogoUrls(organizations.map { it.id })
        return organizations.map { OrganizationView(it, logoUrls[it.id]) }
    }

    // parentId 조직부터 최상위까지 거슬러 올라가 최상위가 앞에 오게 돌려준다(마지막이 parentId 조직).
    // 저장된 계층이 어긋나 같은 조직을 다시 만나도 멈춘다
    private fun chainUpTo(parentId: OrganizationId): List<Organization> {
        val chain = ArrayDeque<Organization>()
        var nextId: OrganizationId? = parentId
        while (nextId != null && chain.none { it.id == nextId }) {
            val next = organizationRepository.findById(nextId) ?: break
            chain.addFirst(next)
            nextId = next.parentId
        }
        return chain.toList()
    }

    // 쪽 번호·크기를 확인하고 그 쪽 첫 조직의 위치를 돌려준다(목록·하위 조직 목록 공통)
    private fun offsetOf(page: Int, size: Int): Long {
        if (page < 0) throw InvalidInputException("요청 값이 올바르지 않습니다: page")
        if (size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        return page.toLong() * size
    }

    private fun notFound(id: OrganizationId) = NotFoundException("조직을 찾을 수 없습니다", "Organization not found: $id")

    private companion object {
        const val MAX_PAGE_SIZE = 100
    }
}
