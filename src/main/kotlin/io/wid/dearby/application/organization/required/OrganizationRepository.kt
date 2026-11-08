package io.wid.dearby.application.organization.required

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationId

// 조직 저장소. 구현은 adaptor/persistence
interface OrganizationRepository {

    fun findById(id: OrganizationId): Organization?

    fun findBySlug(slug: String): Organization?

    // 바로 아래 하위 조직(이름 순)
    fun findChildren(parentId: OrganizationId): List<Organization>

    // 이름 순 목록에서 offset번째부터 limit개
    fun findPage(offset: Long, limit: Int): List<Organization>

    fun count(): Int

    /**
     * 조직을 저장한다. 만든 시각은 지금이다.
     * @throws ConflictException 다른 조직이 같은 slug를 쓸 때(SLUG_ALREADY_TAKEN)
     * @throws InvalidInputException 상위 조직이 없을 때
     */
    @Throws(ConflictException::class, InvalidInputException::class)
    fun create(organization: Organization)

    /**
     * 조직의 값을 모두 바꾼다. 없는 조직이면 false.
     * @throws ConflictException 다른 조직이 같은 slug를 쓸 때(SLUG_ALREADY_TAKEN)
     * @throws InvalidInputException 상위 조직이 없을 때
     */
    @Throws(ConflictException::class, InvalidInputException::class)
    fun update(organization: Organization): Boolean

    /**
     * 조직을 지운다. 없는 조직이면 false.
     * @throws ConflictException 하위 조직이 있을 때(HAS_CHILDREN)
     */
    @Throws(ConflictException::class)
    fun delete(id: OrganizationId): Boolean

    // 트랜잭션이 끝날 때까지 다른 트랜잭션의 계층 바꾸기(상위 조직 고치기)를 기다리게 한다. 순환 확인과 저장 사이에 계층이 바뀌지 않게 한다
    fun lockHierarchy()
}
