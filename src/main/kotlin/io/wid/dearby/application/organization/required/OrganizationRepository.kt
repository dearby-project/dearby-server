package io.wid.dearby.application.organization.required

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationId
import java.time.OffsetDateTime

// 조직 저장소. 구현은 adaptor/persistence
interface OrganizationRepository {

    fun findById(id: OrganizationId): Organization?

    // 고치기 전에 행을 잠그고(select for update) 읽는다. 트랜잭션이 끝날 때까지 같은 조직의 다른 고치기·지우기는 기다린다
    fun findForUpdate(id: OrganizationId): Organization?

    // 이름 순 목록에서 offset번째부터 limit개
    fun findPage(offset: Long, limit: Int): List<Organization>

    fun count(): Int

    // 바로 아래 하위 조직의 이름 순 목록에서 offset번째부터 limit개
    fun findChildren(parentId: OrganizationId, offset: Long, limit: Int): List<Organization>

    fun countChildren(parentId: OrganizationId): Int

    // 조직마다 보여 줄 로고: 자기 로고, 없으면 바로 위 상위 조직부터 올라가며 처음 만난 로고. 어디에도 없는 조직은 빠진다
    fun findLogoUrls(ids: Collection<OrganizationId>): Map<OrganizationId, String>

    /**
     * 조직을 저장한다. 만든 시각은 application이 정해 넘긴다.
     * @throws InvalidInputException 상위 조직이 없을 때
     */
    @Throws(InvalidInputException::class)
    fun create(organization: Organization, createdAt: OffsetDateTime)

    /**
     * 조직의 값을 모두 바꾼다. findForUpdate로 잠근 조직을 넘긴다.
     * @throws InvalidInputException 상위 조직이 없을 때
     */
    @Throws(InvalidInputException::class)
    fun update(organization: Organization)

    /**
     * 조직을 지운다. 없는 조직이면 false.
     * @throws ConflictException 하위 조직이 있을 때(HAS_CHILDREN)
     */
    @Throws(ConflictException::class)
    fun delete(id: OrganizationId): Boolean

    // 트랜잭션이 끝날 때까지 다른 트랜잭션의 계층 바꾸기(상위 조직 고치기)를 기다리게 한다. 순환 확인과 저장 사이에 계층이 바뀌지 않게 한다
    fun lockHierarchy()
}
