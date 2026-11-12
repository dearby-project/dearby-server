package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.RANK_CATEGORIES
import io.wid.dearby.application.rank.required.RankCategoryRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.LocalizedText
import io.wid.dearby.domain.rank.RankCategory
import io.wid.dearby.domain.rank.RankCategoryId
import org.jooq.DSLContext
import org.jooq.Record6
import org.jooq.impl.DSL
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 직급 분류(rank_categories, V41). 직무 분류 저장소(JooqJobCategoryRepository)와 같은 모양이다: 같은 한국어 이름(유일 색인)과
// 외래 키 위반은 제약 이름으로 가려 도메인 오류로 바꾸고, 이름은 jsonb {"ko", "en"}이다(영어가 없으면 키를 넣지 않는다).
// 현직업(profile_current_jobs.rank_category_id, V42)과 조직에서 쓸 직급(종류 기본값 · 조직에 붙인 직급, V45)이 이 표를 가리킨다.
// 그 외래 키 이름으로 고른 사람이 있거나 붙어 있는 분류의 지우기를 409로 가린다(이 저장소는 그 표의 뜻을 모르고 이름만 안다)
@Repository
class JooqRankCategoryRepository(private val dslContext: DSLContext) : RankCategoryRepository {

    // 이름 정렬은 한국어 이름의 ICU 한국어 정렬을 따른다
    override fun findAll(): List<RankCategory> = selectCategories()
        .orderBy(RANK_CATEGORIES.POSITION, NAME_KO.collate(KOREAN_COLLATION), RANK_CATEGORIES.ID)
        .fetch { it.toRankCategory() }

    override fun findForUpdate(id: RankCategoryId): RankCategory? =
        selectCategories().where(RANK_CATEGORIES.ID.eq(id)).forUpdate().fetchOne()?.toRankCategory()

    override fun create(category: RankCategory, createdAt: OffsetDateTime) {
        translated(category.name.ko, deleting = false) {
            dslContext.insertInto(RANK_CATEGORIES)
                .set(RANK_CATEGORIES.ID, category.id)
                .set(RANK_CATEGORIES.PARENT_ID, category.parentId)
                .set(RANK_CATEGORIES.NAME, category.name.toJsonb())
                .set(RANK_CATEGORIES.POSITION, category.position)
                .set(RANK_CATEGORIES.ALIASES, category.aliases.toTypedArray())
                .set(RANK_CATEGORIES.CREATED_AT, createdAt)
                .execute()
        }
    }

    override fun update(category: RankCategory) {
        translated(category.name.ko, deleting = false) {
            dslContext.update(RANK_CATEGORIES)
                .set(RANK_CATEGORIES.PARENT_ID, category.parentId)
                .set(RANK_CATEGORIES.NAME, category.name.toJsonb())
                .set(RANK_CATEGORIES.POSITION, category.position)
                .set(RANK_CATEGORIES.ALIASES, category.aliases.toTypedArray())
                .where(RANK_CATEGORIES.ID.eq(category.id))
                .execute()
        }
    }

    override fun delete(id: RankCategoryId): Boolean = translated(id.toString(), deleting = true) {
        dslContext.deleteFrom(RANK_CATEGORIES).where(RANK_CATEGORIES.ID.eq(id)).execute() == 1
    }

    // 트랜잭션 단위 advisory lock: 트랜잭션이 끝나면 풀린다. 키는 이 용도로만 쓴다(직무 분류의 키와 달라 서로 기다리지 않는다)
    override fun lockHierarchy() {
        dslContext.fetch("select pg_advisory_xact_lock(hashtext(?))", HIERARCHY_LOCK)
    }

    // subject는 로그에만 남기는 이름이나 id. 부모 외래 키 위반은 지우기(deleting)면 아래 분류가 있는 것이고 쓰기면 없는 부모다
    private fun <T> translated(subject: String, deleting: Boolean, write: () -> T): T = try {
        write()
    } catch (e: DataIntegrityViolationException) {
        throw when (constraintOf(e)) {
            NAME_KEY -> ConflictException(
                "같은 자리에 같은 한국어 이름의 분류가 이미 있습니다",
                "Rank category name taken: $subject",
                "RANK_CATEGORY_NAME_TAKEN",
            )

            PARENT_KEY -> if (deleting) {
                ConflictException(
                    "아래 분류가 있는 분류는 지울 수 없습니다. 아래 분류를 먼저 옮기거나 지워 주세요",
                    "Rank category has children: $subject",
                    "HAS_CHILDREN",
                )
            } else {
                InvalidInputException("부모 분류를 찾을 수 없습니다", "Parent rank category not found: $subject")
            }

            CURRENT_JOB_KEY -> ConflictException(
                "현직업으로 고른 사람이 있는 분류는 지울 수 없습니다",
                "Rank category in use: $subject",
                "RANK_CATEGORY_IN_USE",
            )

            ATTACHED_KEY, DEFAULT_KEY -> ConflictException(
                "조직에 붙었거나 조직 종류의 기본값인 분류는 지울 수 없습니다. 먼저 떼거나 기본값을 바꿔 주세요",
                "Rank category attached or a kind default: $subject",
                "RANK_CATEGORY_ATTACHED",
            )

            else -> e
        }
    }

    private fun selectCategories() = dslContext.select(
        RANK_CATEGORIES.ID,
        RANK_CATEGORIES.PARENT_ID,
        NAME_KO,
        NAME_EN,
        RANK_CATEGORIES.POSITION,
        RANK_CATEGORIES.ALIASES,
    ).from(RANK_CATEGORIES)

    private fun Record6<RankCategoryId?, RankCategoryId?, String?, String?, Int?, Array<String?>?>.toRankCategory() =
        RankCategory(
            value1()!!,
            value2(),
            LocalizedText(value3()!!, value4()),
            value5()!!,
            value6().orEmpty().filterNotNull(),
        )

    // 영어가 없으면(null) 키를 넣지 않는다
    private fun LocalizedText.toJsonb() =
        DSL.jsonbObject(DSL.jsonEntry("ko", DSL.value(ko)), DSL.jsonEntry("en", DSL.value(en))).absentOnNull()

    private companion object {
        val NAME_KO = DSL.jsonbGetAttributeAsText(RANK_CATEGORIES.NAME, "ko")
        val NAME_EN = DSL.jsonbGetAttributeAsText(RANK_CATEGORIES.NAME, "en")

        // 따옴표가 붙는 이름으로 넘긴다(하이픈이 든 정렬 이름)
        val KOREAN_COLLATION = DSL.collation(DSL.name("ko-KR-x-icu"))
        const val NAME_KEY = "rank_categories_parent_name_key"
        const val PARENT_KEY = "rank_categories_parent_id_fkey"
        const val CURRENT_JOB_KEY = "profile_current_jobs_rank_category_id_fkey"
        const val ATTACHED_KEY = "organization_rank_categories_rank_category_id_fkey" // 조직에 붙인 직급(V45)
        const val DEFAULT_KEY = "rank_category_defaults_rank_category_id_fkey" // 종류 기본값(V45)
        const val HIERARCHY_LOCK = "rank_categories.parent_id"
    }
}
