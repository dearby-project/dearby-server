package io.wid.dearby.application.organization.required

import io.wid.dearby.application.organization.OrganizationListFilter
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationDesignation
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationIdentifier
import io.wid.dearby.domain.organization.OrganizationIdentifierSource
import io.wid.dearby.domain.organization.Region
import java.time.OffsetDateTime

// 조직 저장소. 구현은 adaptor/persistence
@Suppress("TooManyFunctions") // 함수 하나가 쿼리 하나다
interface OrganizationRepository {

    // 확인 여부와 관계없이 찾는다. 공개 조회에서 미확인 조직을 빼는 것은 application이 한다
    fun findById(id: OrganizationId): Organization?

    // 고치기 전에 행을 잠그고(select for update) 읽는다. 트랜잭션이 끝날 때까지 같은 조직의 다른 고치기·지우기는 기다린다
    fun findForUpdate(id: OrganizationId): Organization?

    // 조건(OrganizationListFilter)에 맞는 조직의 이름 순 목록에서 offset번째부터 limit개. query가 있으면 이름에 그 글자가 든 조직만
    // (대소문자 무시) 이름이 query로 시작하는 조직을 앞에 둔다(#176). queryRegions가 있으면 그 지역에서 나머지 낱말이 이름에 맞는
    // 조직도 그 뒤에 준다(#228)
    fun findPage(filter: OrganizationListFilter, offset: Long, limit: Int): List<Organization>

    fun count(filter: OrganizationListFilter): Int

    // 저장한 지역 가운데 시군구가 cityNames 안에 있는 것(#228, 검색어의 시군구 낱말 풀이). 확인 여부와 관계없이 본다
    fun findRegionsOfCities(cityNames: Collection<String>): Set<Region>

    // 바로 아래 확인된 하위 조직의 이름 순 목록에서 offset번째부터 limit개
    fun findChildren(parentId: OrganizationId, offset: Long, limit: Int): List<Organization>

    fun countChildren(parentId: OrganizationId): Int

    // ids 조직마다 바로 아래 확인된 하위 조직 수(#210). 하위 조직이 없는 조직은 빠진다
    fun countChildrenOf(ids: Collection<OrganizationId>): Map<OrganizationId, Int>

    // ids 가운데 source의 식별 번호가 있는 조직(#210: 공정위 기업집단 코드로 기업집단을 안다)
    fun findIdsWithIdentifier(
        ids: Collection<OrganizationId>,
        source: OrganizationIdentifierSource,
    ): Set<OrganizationId>

    // ids 조직과 그 위쪽 조직(상위, 상위의 상위 …)을 모두 한 번에 읽는다. 순서는 없다
    fun findWithAncestors(ids: Collection<OrganizationId>): List<Organization>

    /**
     * 조직을 저장한다. 만든 시각과 만든 사람은 application이 정해 넘긴다. 가져오기로 만든 조직은 만든 사람이 없다(#176).
     * @throws InvalidInputException 상위 조직이 없을 때
     */
    @Throws(InvalidInputException::class)
    fun create(organization: Organization, createdAt: OffsetDateTime, createdBy: UserId?)

    // 같은 이름(대소문자 무시)의 미확인 조직이 있으면 그 id, 없으면 candidate(미확인 조직)를 저장하고 그 id(#139).
    // 동시에 같은 이름을 넣어도 미확인 이름 유일 색인 때문에 하나만 생긴다
    fun findOrCreateUnverified(candidate: Organization, createdAt: OffsetDateTime, createdBy: UserId): OrganizationId

    /**
     * 조직의 값을 모두 바꾼다. findForUpdate로 잠근 조직을 넘긴다.
     * @throws InvalidInputException 상위 조직이 없을 때
     * @throws ConflictException 미확인 조직의 이름을 같은 이름의 다른 미확인 조직과 같게 바꿀 때(ORGANIZATION_NAME_TAKEN)
     */
    @Throws(InvalidInputException::class, ConflictException::class)
    fun update(organization: Organization)

    /**
     * 조직을 지운다. 없는 조직이면 false. 고른 사람이 없는 조직별 직업은 함께 지워진다.
     * @throws ConflictException 하위 조직이 있을 때(HAS_CHILDREN), 프로그램이 있을 때(HAS_PROGRAMS),
     * 현직업으로 고른 사람이 있을 때(HAS_CURRENT_JOBS)
     */
    @Throws(ConflictException::class)
    fun delete(id: OrganizationId): Boolean

    // before 전에 탈퇴한 계정이 만든 조직의 만든 사람(created_by)을 비운다(탈퇴 30일 파기, #139). 조직은 지우지 않는다. 비운 조직 수
    fun forgetCreatorsWithdrawnBefore(before: OffsetDateTime): Int

    // 조직의 식별 번호와 연도별 표시(#176). 식별 번호는 출처 순, 표시는 연도가 늦은 것부터
    fun findIdentifiers(id: OrganizationId): List<OrganizationIdentifier>

    fun findDesignations(id: OrganizationId): List<OrganizationDesignation>

    /**
     * 조직의 식별 번호를 identifiers로 통째로 바꾼다(#176).
     * @throws ConflictException 다른 조직이 같은 출처의 같은 값을 가질 때(IDENTIFIER_TAKEN)
     */
    @Throws(ConflictException::class)
    fun replaceIdentifiers(id: OrganizationId, identifiers: List<OrganizationIdentifier>)

    // 조직의 연도별 표시를 designations로 통째로 바꾼다(#176)
    fun replaceDesignations(id: OrganizationId, designations: List<OrganizationDesignation>)

    // 로고 자동 받기 기록을 지운다(막기를 풀 때, 다음 받기 작업이 다시 받게)
    fun forgetLogoFetch(id: OrganizationId)

    // 트랜잭션이 끝날 때까지 다른 트랜잭션의 계층 바꾸기(상위 조직 고치기)를 기다리게 한다. 순환 확인과 저장 사이에 계층이 바뀌지 않게 한다
    fun lockHierarchy()
}
