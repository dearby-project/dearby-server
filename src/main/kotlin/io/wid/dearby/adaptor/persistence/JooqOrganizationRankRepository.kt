package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATION_RANK_CATEGORIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.RANK_CATEGORY_DEFAULTS
import io.wid.dearby.application.organizationrank.required.OrganizationRankRepository
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organizationrank.RankDefaultKind
import io.wid.dearby.domain.rank.RankCategoryId
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository

// 조직에서 쓸 직급(V45, #231): 종류 기본값(rank_category_defaults)과 조직에 붙인 직급(organization_rank_categories).
// 외래 키 위반은 제약 이름으로 가려 도메인 오류로 바꾼다. 직급 분류를 지울 때 이 두 표가 막는 것은 직급 저장소가 409로 바꾼다
@Repository
class JooqOrganizationRankRepository(private val dslContext: DSLContext) : OrganizationRankRepository {

    override fun findDefaults(): Map<RankDefaultKind, RankCategoryId> = dslContext
        .select(RANK_CATEGORY_DEFAULTS.KIND, RANK_CATEGORY_DEFAULTS.RANK_CATEGORY_ID)
        .from(RANK_CATEGORY_DEFAULTS)
        .fetch()
        .associate { RankDefaultKind.valueOf(it.value1()!!) to it.value2()!! }

    override fun findAttached(organizationIds: Collection<OrganizationId>): Map<OrganizationId, RankCategoryId> =
        selectAttached(ORGANIZATION_RANK_CATEGORIES.ORGANIZATION_ID.`in`(organizationIds))

    override fun findAllAttached(): Map<OrganizationId, RankCategoryId> = selectAttached(DSL.noCondition())

    override fun putDefault(kind: RankDefaultKind, rankCategoryId: RankCategoryId) {
        translated(rankCategoryId) {
            dslContext.insertInto(RANK_CATEGORY_DEFAULTS)
                .set(RANK_CATEGORY_DEFAULTS.KIND, kind.name)
                .set(RANK_CATEGORY_DEFAULTS.RANK_CATEGORY_ID, rankCategoryId)
                .onConflict(RANK_CATEGORY_DEFAULTS.KIND)
                .doUpdate()
                .set(RANK_CATEGORY_DEFAULTS.RANK_CATEGORY_ID, rankCategoryId)
                .execute()
        }
    }

    override fun deleteDefault(kind: RankDefaultKind) {
        dslContext.deleteFrom(RANK_CATEGORY_DEFAULTS).where(RANK_CATEGORY_DEFAULTS.KIND.eq(kind.name)).execute()
    }

    override fun attach(organizationId: OrganizationId, rankCategoryId: RankCategoryId) {
        translated(rankCategoryId) {
            dslContext.insertInto(ORGANIZATION_RANK_CATEGORIES)
                .set(ORGANIZATION_RANK_CATEGORIES.ORGANIZATION_ID, organizationId)
                .set(ORGANIZATION_RANK_CATEGORIES.RANK_CATEGORY_ID, rankCategoryId)
                .onConflict(ORGANIZATION_RANK_CATEGORIES.ORGANIZATION_ID)
                .doUpdate()
                .set(ORGANIZATION_RANK_CATEGORIES.RANK_CATEGORY_ID, rankCategoryId)
                .execute()
        }
    }

    override fun detach(organizationId: OrganizationId) {
        dslContext.deleteFrom(ORGANIZATION_RANK_CATEGORIES)
            .where(ORGANIZATION_RANK_CATEGORIES.ORGANIZATION_ID.eq(organizationId))
            .execute()
    }

    private fun selectAttached(condition: Condition) = dslContext
        .select(ORGANIZATION_RANK_CATEGORIES.ORGANIZATION_ID, ORGANIZATION_RANK_CATEGORIES.RANK_CATEGORY_ID)
        .from(ORGANIZATION_RANK_CATEGORIES)
        .where(condition)
        .fetch()
        .associate { it.value1()!! to it.value2()!! }

    // 없는 직급 분류는 400, 없는 조직은 404
    private fun translated(rankCategoryId: RankCategoryId, write: () -> Unit) = try {
        write()
    } catch (e: DataIntegrityViolationException) {
        throw when (constraintOf(e)) {
            DEFAULT_RANK_KEY, ATTACHED_RANK_KEY -> InvalidInputException(
                "직급 분류를 찾을 수 없습니다: rankCategoryId",
                "Rank category not found: $rankCategoryId",
            )

            ORGANIZATION_KEY -> NotFoundException("조직을 찾을 수 없습니다", "Organization not found on rank attach")

            else -> e
        }
    }

    private companion object {
        const val DEFAULT_RANK_KEY = "rank_category_defaults_rank_category_id_fkey"
        const val ATTACHED_RANK_KEY = "organization_rank_categories_rank_category_id_fkey"
        const val ORGANIZATION_KEY = "organization_rank_categories_organization_id_fkey"
    }
}
