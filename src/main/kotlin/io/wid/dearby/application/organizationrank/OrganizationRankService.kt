package io.wid.dearby.application.organizationrank

import io.wid.dearby.application.organization.OrganizationService
import io.wid.dearby.application.organizationrank.required.OrganizationRankRepository
import io.wid.dearby.application.rank.RankCategoryNode
import io.wid.dearby.application.rank.RankCategoryService
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organizationrank.RankDefaultKind
import io.wid.dearby.domain.rank.RankCategoryId
import io.wid.dearby.domain.rank.RankCategoryPath
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

// 조직에서 쓸 직급(docs/api/rank-category.md "조직에서 쓸 직급", #231): 조직 종류마다의 기본 직급 묶음과 조직에 붙인 직급.
// 조직(organization)과 직급(rank)을 잇는 다리라 둘을 한 방향으로 부르고 둘은 이 모듈을 모른다(프로필이 둘을 부르는 것과 같다).
// 쓸 직급은 자기나 가장 가까운 상위 조직에 붙인 것, 없으면 자기 종류의 기본값이다. 프로필 저장은 이것과 맞는지 검사하지 않는다
// (고르기 화면의 제안). 붙이기 · 기본값 정하기는 운영자만 한다(컨트롤러가 막는다).
// 붙인 조직을 지우면 붙이기도 함께 지워지고(외래 키 cascade), 붙어 있거나 기본값인 직급은 지울 수 없다(직급 저장소가 409로 바꾼다)
@Service
class OrganizationRankService(
    private val organizationService: OrganizationService,
    private val rankCategoryService: RankCategoryService,
    private val organizationRankRepository: OrganizationRankRepository,
) {

    /**
     * 조직에서 쓸 직급. 미확인 조직도 같은 차례로 정한다(현직업은 미확인 조직을 가리킬 수 있고 대개 종류를 몰라 빈 결과다).
     * @throws NotFoundException 없는 조직일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun resolve(id: OrganizationId): OrganizationRanks {
        val detail = organizationService.findDetails(listOf(id))[id] ?: throw notFound(id)
        val organization = detail.organization.organization
        // 자기부터 위로
        val chain = listOf(organization) + detail.ancestors.map { it.organization }.asReversed()
        val attached = organizationRankRepository.findAttached(chain.map { it.id })
        val source = chain.firstOrNull { it.id in attached }
        if (source != null) {
            val category = rankCategoryService.subtree(attached.getValue(source.id)) ?: return OrganizationRanks.NONE
            return OrganizationRanks(category, if (source.id == id) RankSource.SELF else RankSource.ANCESTOR, source)
        }
        val kind = RankDefaultKind.of(organization.attributes) ?: return OrganizationRanks.NONE
        val category = organizationRankRepository.findDefaults()[kind]?.let(rankCategoryService::subtree)
            ?: return OrganizationRanks.NONE
        return OrganizationRanks(category, RankSource.DEFAULT, null)
    }

    /**
     * 조직에 직급 분류를 붙이고(있으면 바꾼다) 쓸 직급을 돌려준다.
     * @throws NotFoundException 없는 조직일 때
     * @throws InvalidInputException 없는 직급 분류일 때
     */
    @Throws(NotFoundException::class, InvalidInputException::class)
    @Transactional
    fun attach(id: OrganizationId, rankCategoryId: RankCategoryId): OrganizationRanks {
        organizationRankRepository.attach(id, rankCategoryId)
        return resolve(id)
    }

    /**
     * 조직에 붙인 직급을 뗀다(붙인 것이 없어도 된다). 그 뒤로는 상위 조직의 것이나 종류 기본값을 쓴다.
     * @throws NotFoundException 없는 조직일 때
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun detach(id: OrganizationId) {
        if (organizationService.findDetails(listOf(id)).isEmpty()) throw notFound(id)
        organizationRankRepository.detach(id)
    }

    // 운영자 개요: 다섯 종류의 기본값(비면 null)과 직급을 붙인 조직. 붙어 있거나 기본값인 직급을 지우려면(409) 여기서 찾아 뗀다
    @Transactional(readOnly = true)
    fun assignments(): RankAssignments {
        val defaults = organizationRankRepository.findDefaults()
        val attached = organizationRankRepository.findAllAttached()
        val paths = rankCategoryService.findPaths(defaults.values + attached.values)
        val organizations = organizationService.findDetails(attached.keys)
        return RankAssignments(
            RankDefaultKind.entries.associateWith { defaults[it]?.let(paths::get) },
            attached.mapNotNull { (organizationId, rankCategoryId) ->
                val organization = organizations[organizationId]?.organization?.organization
                val path = paths[rankCategoryId]
                if (organization == null || path == null) null else RankAttachment(organization, path)
            },
        )
    }

    /**
     * kind의 기본값을 직급 분류 rankCategoryId로 둔다.
     * @throws InvalidInputException 없는 직급 분류일 때
     */
    @Throws(InvalidInputException::class)
    @Transactional
    fun putDefault(kind: RankDefaultKind, rankCategoryId: RankCategoryId): RankCategoryPath {
        organizationRankRepository.putDefault(kind, rankCategoryId)
        return rankCategoryService.findPaths(listOf(rankCategoryId)).getValue(rankCategoryId)
    }

    // kind의 기본값을 비운다(비어 있어도 된다). 그 종류의 조직은 붙인 것이 없으면 빈 결과다
    @Transactional
    fun deleteDefault(kind: RankDefaultKind) = organizationRankRepository.deleteDefault(kind)

    private fun notFound(id: OrganizationId) = NotFoundException("조직을 찾을 수 없습니다", "Organization not found: $id")
}

// 쓸 직급이 어디서 왔는지: 이 조직에 붙인 것, 상위 조직에 붙인 것, 종류 기본값
enum class RankSource { SELF, ANCESTOR, DEFAULT }

// 조직에서 쓸 직급: 쓸 직급 나무 조각(붙인 노드나 기본값 노드가 뿌리)과 어디서 왔는지. 붙인 것에서 왔으면 attachedTo가 붙인 조직(자기나 상위)이다.
// 쓸 것이 없으면 모두 null이다
data class OrganizationRanks(val category: RankCategoryNode?, val source: RankSource?, val attachedTo: Organization?) {
    companion object {
        val NONE = OrganizationRanks(null, null, null)
    }
}

// 운영자 개요의 붙이기 하나
data class RankAttachment(val organization: Organization, val category: RankCategoryPath)

// 운영자 개요: 종류마다 기본값(다섯 종류 모두, 비면 null)과 붙이기 목록
data class RankAssignments(
    val defaults: Map<RankDefaultKind, RankCategoryPath?>,
    val attachments: List<RankAttachment>,
)
