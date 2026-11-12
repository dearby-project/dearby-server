package io.wid.dearby.application.organizationrank.required

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organizationrank.RankDefaultKind
import io.wid.dearby.domain.rank.RankCategoryId

// 조직에서 쓸 직급의 저장소(종류 기본값, 조직에 붙인 직급). 구현은 adaptor/persistence
interface OrganizationRankRepository {

    // 종류마다 기본값으로 둔 직급 분류. 비운 종류는 빠진다
    fun findDefaults(): Map<RankDefaultKind, RankCategoryId>

    // organizationIds 가운데 직급을 붙인 조직과 그 직급 분류. 붙인 것이 없는 조직은 빠진다
    fun findAttached(organizationIds: Collection<OrganizationId>): Map<OrganizationId, RankCategoryId>

    // 직급을 붙인 모든 조직(운영자가 어디 붙었는지 찾는 개요, 짧은 목록)
    fun findAllAttached(): Map<OrganizationId, RankCategoryId>

    /**
     * kind의 기본값을 rankCategoryId로 둔다(있으면 바꾼다).
     * @throws InvalidInputException 없는 직급 분류일 때
     */
    @Throws(InvalidInputException::class)
    fun putDefault(kind: RankDefaultKind, rankCategoryId: RankCategoryId)

    fun deleteDefault(kind: RankDefaultKind)

    /**
     * 조직에 직급 분류를 붙인다(있으면 바꾼다).
     * @throws InvalidInputException 없는 직급 분류일 때
     * @throws NotFoundException 없는 조직일 때
     */
    @Throws(InvalidInputException::class, NotFoundException::class)
    fun attach(organizationId: OrganizationId, rankCategoryId: RankCategoryId)

    fun detach(organizationId: OrganizationId)
}
