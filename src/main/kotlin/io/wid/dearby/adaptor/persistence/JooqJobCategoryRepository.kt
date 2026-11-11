package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.JOB_CATEGORIES
import io.wid.dearby.application.job.required.JobCategoryRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.LocalizedText
import io.wid.dearby.domain.job.JobCategory
import io.wid.dearby.domain.job.JobCategoryId
import org.jooq.DSLContext
import org.jooq.Record6
import org.jooq.impl.DSL
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 직무 분류(job_categories, V28 · 별칭 V32). 같은 한국어 이름(유일 색인)과 외래 키 위반은 제약 이름으로 가려 도메인 오류로 바꾼다.
// 이름은 jsonb {"ko", "en"}이고 jOOQ 식으로 쓰고 읽는다(영어가 없으면 키를 넣지 않는다).
// 분류를 지우면 고른 사람이 없는 조직별 직업(organization_jobs)은 cascade로 함께 지워지고, 고른 사람이 있으면 현직업의 외래 키가 막는다
@Repository
class JooqJobCategoryRepository(private val dslContext: DSLContext) : JobCategoryRepository {

    // 이름 정렬은 한국어 이름의 ICU 한국어 정렬을 따른다
    override fun findAll(): List<JobCategory> = selectCategories()
        .orderBy(JOB_CATEGORIES.POSITION, NAME_KO.collate(KOREAN_COLLATION), JOB_CATEGORIES.ID)
        .fetch { it.toJobCategory() }

    override fun findForUpdate(id: JobCategoryId): JobCategory? =
        selectCategories().where(JOB_CATEGORIES.ID.eq(id)).forUpdate().fetchOne()?.toJobCategory()

    override fun create(category: JobCategory, createdAt: OffsetDateTime) {
        translated(category.name.ko, deleting = false) {
            dslContext.insertInto(JOB_CATEGORIES)
                .set(JOB_CATEGORIES.ID, category.id)
                .set(JOB_CATEGORIES.PARENT_ID, category.parentId)
                .set(JOB_CATEGORIES.NAME, category.name.toJsonb())
                .set(JOB_CATEGORIES.POSITION, category.position)
                .set(JOB_CATEGORIES.ALIASES, category.aliases.toTypedArray())
                .set(JOB_CATEGORIES.CREATED_AT, createdAt)
                .execute()
        }
    }

    override fun update(category: JobCategory) {
        translated(category.name.ko, deleting = false) {
            dslContext.update(JOB_CATEGORIES)
                .set(JOB_CATEGORIES.PARENT_ID, category.parentId)
                .set(JOB_CATEGORIES.NAME, category.name.toJsonb())
                .set(JOB_CATEGORIES.POSITION, category.position)
                .set(JOB_CATEGORIES.ALIASES, category.aliases.toTypedArray())
                .where(JOB_CATEGORIES.ID.eq(category.id))
                .execute()
        }
    }

    override fun delete(id: JobCategoryId): Boolean = translated(id.toString(), deleting = true) {
        dslContext.deleteFrom(JOB_CATEGORIES).where(JOB_CATEGORIES.ID.eq(id)).execute() == 1
    }

    // 트랜잭션 단위 advisory lock: 트랜잭션이 끝나면 풀린다. 키는 이 용도로만 쓴다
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
                "Job category name taken: $subject",
                "JOB_CATEGORY_NAME_TAKEN",
            )

            PARENT_KEY -> if (deleting) {
                ConflictException(
                    "아래 분류가 있는 분류는 지울 수 없습니다. 아래 분류를 먼저 옮기거나 지워 주세요",
                    "Job category has children: $subject",
                    "HAS_CHILDREN",
                )
            } else {
                InvalidInputException("부모 분류를 찾을 수 없습니다", "Parent job category not found: $subject")
            }

            DESIRED_JOB_KEY, CURRENT_JOB_KEY -> ConflictException(
                "현직업이나 희망 직무로 고른 사람이 있는 분류는 지울 수 없습니다",
                "Job category in use: $subject",
                "JOB_CATEGORY_IN_USE",
            )

            else -> e
        }
    }

    private fun selectCategories() = dslContext.select(
        JOB_CATEGORIES.ID,
        JOB_CATEGORIES.PARENT_ID,
        NAME_KO,
        NAME_EN,
        JOB_CATEGORIES.POSITION,
        JOB_CATEGORIES.ALIASES,
    ).from(JOB_CATEGORIES)

    private fun Record6<JobCategoryId?, JobCategoryId?, String?, String?, Int?, Array<String?>?>.toJobCategory() =
        JobCategory(
            value1()!!,
            value2(),
            LocalizedText(value3()!!, value4()),
            value5()!!,
            value6().orEmpty().filterNotNull(),
        )

    // 영어가 없으면(null) 키를 넣지 않는다(jsonb_strip_nulls)
    private fun LocalizedText.toJsonb() =
        DSL.jsonbObject(DSL.jsonEntry("ko", DSL.value(ko)), DSL.jsonEntry("en", DSL.value(en))).absentOnNull()

    private companion object {
        val NAME_KO = DSL.jsonbGetAttributeAsText(JOB_CATEGORIES.NAME, "ko")
        val NAME_EN = DSL.jsonbGetAttributeAsText(JOB_CATEGORIES.NAME, "en")

        // 따옴표가 붙는 이름으로 넘긴다(하이픈이 든 정렬 이름)
        val KOREAN_COLLATION = DSL.collation(DSL.name("ko-KR-x-icu"))
        const val NAME_KEY = "job_categories_parent_name_key"
        const val PARENT_KEY = "job_categories_parent_id_fkey"
        const val DESIRED_JOB_KEY = "profile_desired_jobs_job_category_id_fkey"
        const val CURRENT_JOB_KEY = "profile_current_jobs_organization_job_id_fkey"
        const val HIERARCHY_LOCK = "job_categories.parent_id"
    }
}
