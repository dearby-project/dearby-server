package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_EMBEDDINGS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.JOB_CATEGORY_EMBEDDINGS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAM_REGISTRATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAM_TAGS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.TAGS
import io.wid.dearby.application.recommendation.required.EmbeddingRepository
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.job.JobCategoryId
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.recommendation.EmbeddingSource
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL.field
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

// 활동 · 직무 분류 임베딩(V85). pgvector halfvec 열은 jOOQ가 타입을 몰라(생성 코드 Any?) 글자로 쓰고(cast(? as halfvec)) 글자로 읽는다("[0.1,…]").
// 글 재료는 활동 · 프로그램 · 등록 · 조직 · 태그 표를 읽기만 한다
@Repository
class JooqEmbeddingRepository(private val dslContext: DSLContext) : EmbeddingRepository {

    override fun activitySources(): List<EmbeddingSource> {
        val registered = ORGANIZATIONS.`as`("registered")
        val rows = dslContext.select(
            ACTIVITIES.ID,
            ACTIVITIES.PROGRAM_ID,
            PROGRAMS.NAME,
            ORGANIZATIONS.NAME,
            registered.NAME,
            ACTIVITIES.NAME,
            PROGRAMS.KIND,
            PROGRAMS.DESCRIPTION,
            PROGRAMS.TAKEAWAYS,
            PROGRAMS.RECOMMENDED_FOR,
            ACTIVITIES.ELIGIBILITY,
            ACTIVITIES.PREFERRED_ELIGIBILITY,
            ACTIVITIES.PLACE_REGION_CODE,
            ACTIVITIES.DESCRIPTION,
        )
            .from(ACTIVITIES)
            .join(PROGRAMS).on(PROGRAMS.ID.eq(ACTIVITIES.PROGRAM_ID))
            .leftJoin(PROGRAM_REGISTRATIONS).on(PROGRAM_REGISTRATIONS.PROGRAM_ID.eq(PROGRAMS.ID))
            .leftJoin(ORGANIZATIONS).on(ORGANIZATIONS.ID.eq(PROGRAMS.ORGANIZATION_ID))
            .leftJoin(registered).on(registered.ID.eq(PROGRAM_REGISTRATIONS.ORGANIZATION_ID))
            .fetch()
        val tags = tagNames()
        return rows.map {
            EmbeddingSource(
                activityId = it.value1()!!,
                programName = it.value3()!!,
                organizationNames = listOfNotNull(it.value4(), it.value5()).distinct(),
                activityName = it.value6()!!,
                kind = ProgramKind.valueOf(it.value7()!!),
                tags = tags[it.value2()!!].orEmpty(),
                summary = it.value8(),
                highlights = it.value9().orEmpty().filterNotNull(),
                audience = listOf(it.value11(), it.value12(), it.value10()).flatMap { lines ->
                    lines.orEmpty().filterNotNull()
                },
                region = it.value13(),
                description = it.value14(),
            )
        }
    }

    // 프로그램마다 태그 이름(붙인 순서)
    private fun tagNames(): Map<ProgramId, List<String>> = dslContext.select(PROGRAM_TAGS.PROGRAM_ID, TAGS.NAME)
        .from(PROGRAM_TAGS)
        .join(TAGS).on(TAGS.ID.eq(PROGRAM_TAGS.TAG_ID))
        .orderBy(PROGRAM_TAGS.PROGRAM_ID, PROGRAM_TAGS.POSITION)
        .fetchGroups({ it.value1()!! }, { it.value2()!! })

    override fun activityHashes(model: String): Map<ActivityId, String> =
        dslContext.select(ACTIVITY_EMBEDDINGS.ACTIVITY_ID, ACTIVITY_EMBEDDINGS.SOURCE_HASH)
            .from(ACTIVITY_EMBEDDINGS)
            .where(ACTIVITY_EMBEDDINGS.MODEL.eq(model))
            .fetch { it.value1()!! to it.value2()!! }
            .toMap()

    override fun saveActivity(activityId: ActivityId, model: String, vector: FloatArray, hash: String) {
        // 그 사이 활동이 지워졌으면 넣지 않는다(외래 키 오류 대신 0행)
        dslContext.execute(
            """
            insert into activity_embeddings (activity_id, model, embedding, source_hash, updated_at)
            select id, ?, cast(? as halfvec), ?, now() from activities where id = ?
            on conflict (activity_id, model) do update
                set embedding = excluded.embedding, source_hash = excluded.source_hash, updated_at = excluded.updated_at
            """.trimIndent(),
            model,
            text(vector),
            hash,
            activityId,
        )
    }

    override fun activityVectors(model: String): Map<ActivityId, FloatArray> =
        dslContext.select(ACTIVITY_EMBEDDINGS.ACTIVITY_ID, asText(ACTIVITY_EMBEDDINGS.EMBEDDING))
            .from(ACTIVITY_EMBEDDINGS)
            .where(ACTIVITY_EMBEDDINGS.MODEL.eq(model))
            .fetch { it.value1()!! to floats(it.value2()!!) }
            .toMap()

    override fun jobCategoryHashes(model: String): Map<JobCategoryId, String> =
        dslContext.select(JOB_CATEGORY_EMBEDDINGS.JOB_CATEGORY_ID, JOB_CATEGORY_EMBEDDINGS.SOURCE_HASH)
            .from(JOB_CATEGORY_EMBEDDINGS)
            .where(JOB_CATEGORY_EMBEDDINGS.MODEL.eq(model))
            .fetch { it.value1()!! to it.value2()!! }
            .toMap()

    override fun saveJobCategory(jobCategoryId: JobCategoryId, model: String, vector: FloatArray, hash: String) {
        dslContext.execute(
            """
            insert into job_category_embeddings (job_category_id, model, embedding, source_hash, updated_at)
            select id, ?, cast(? as halfvec), ?, now() from job_categories where id = ?
            on conflict (job_category_id, model) do update
                set embedding = excluded.embedding, source_hash = excluded.source_hash, updated_at = excluded.updated_at
            """.trimIndent(),
            model,
            text(vector),
            hash,
            jobCategoryId,
        )
    }

    override fun jobCategoryVectors(ids: Collection<JobCategoryId>, model: String): Map<JobCategoryId, FloatArray> =
        dslContext.select(JOB_CATEGORY_EMBEDDINGS.JOB_CATEGORY_ID, asText(JOB_CATEGORY_EMBEDDINGS.EMBEDDING))
            .from(JOB_CATEGORY_EMBEDDINGS)
            .where(JOB_CATEGORY_EMBEDDINGS.MODEL.eq(model), JOB_CATEGORY_EMBEDDINGS.JOB_CATEGORY_ID.`in`(ids))
            .fetch { it.value1()!! to floats(it.value2()!!) }
            .toMap()

    @Transactional
    override fun deleteOtherModels(model: String) {
        dslContext.deleteFrom(ACTIVITY_EMBEDDINGS).where(ACTIVITY_EMBEDDINGS.MODEL.ne(model)).execute()
        dslContext.deleteFrom(JOB_CATEGORY_EMBEDDINGS).where(JOB_CATEGORY_EMBEDDINGS.MODEL.ne(model)).execute()
    }

    private companion object {
        fun asText(column: Field<*>): Field<String> = field("{0}::text", String::class.java, column)

        // 쓰기는 cast(? as halfvec)에 이 글자를 넘긴다
        fun text(vector: FloatArray): String = vector.joinToString(",", "[", "]")

        // pgvector의 글자 꼴 "[0.1,-0.2,…]"
        fun floats(text: String): FloatArray {
            val body = text.trim().removePrefix("[").removeSuffix("]")
            if (body.isBlank()) return FloatArray(0)
            val parts = body.split(',')
            return FloatArray(parts.size) { parts[it].trim().toFloat() }
        }
    }
}
