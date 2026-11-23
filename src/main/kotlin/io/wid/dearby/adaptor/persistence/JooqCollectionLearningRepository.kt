package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.CollectionHintsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.CollectionLearningsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.COLLECTION_HINTS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.COLLECTION_LEARNINGS
import io.wid.dearby.application.collection.required.CollectionLearningRepository
import io.wid.dearby.domain.collection.CollectedField
import io.wid.dearby.domain.collection.CollectionHint
import io.wid.dearby.domain.collection.CollectionLearning
import io.wid.dearby.domain.collection.LearnedField
import io.wid.dearby.domain.collection.LearningStatus
import io.wid.dearby.domain.collection.LearningTrigger
import io.wid.dearby.domain.program.ProgramId
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.stereotype.Repository
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

// 방법 알아내기 · 운영자 힌트의 표(V93). 칸별 결과(results) · 기록(stats)은 jsonb에 올라온 모양 그대로 둔다
@Repository
class JooqCollectionLearningRepository(private val dslContext: DSLContext, private val jsonMapper: JsonMapper) :
    CollectionLearningRepository {

    override fun createLearning(learning: CollectionLearning) {
        dslContext.insertInto(LN)
            .set(LN.ID, learning.id)
            .set(LN.PROGRAM_ID, learning.programId)
            .set(LN.ITEM_ID, learning.itemId)
            .set(LN.RUN_ID, learning.runId)
            .set(LN.TRIGGER, learning.trigger.name)
            .set(LN.STATUS, learning.status.name)
            .set(LN.FIELDS, keys(learning.fields))
            .set(LN.REQUESTED_BY, learning.requestedBy)
            .set(LN.REQUESTED_AT, learning.requestedAt)
            .execute()
    }

    override fun updateLearning(learning: CollectionLearning) {
        dslContext.update(LN)
            .set(LN.STATUS, learning.status.name)
            .set(LN.TRIGGER, learning.trigger.name)
            .set(LN.FIELDS, keys(learning.fields))
            .set(LN.RESULTS, learning.results?.let(::json))
            .set(LN.BASE_INSTRUCTION_ID, learning.baseInstructionId)
            .set(LN.INSTRUCTION_ID, learning.instructionId)
            .set(LN.MODEL, learning.model)
            .set(LN.STATS, learning.stats?.let(::json))
            .set(LN.ERROR, learning.error)
            .set(LN.REQUESTED_BY, learning.requestedBy)
            .set(LN.REQUESTED_AT, learning.requestedAt)
            .set(LN.STARTED_AT, learning.startedAt)
            .set(LN.FINISHED_AT, learning.finishedAt)
            .where(LN.ID.eq(learning.id))
            .execute()
    }

    override fun findLearning(id: UUID): CollectionLearning? =
        dslContext.selectFrom(LN).where(LN.ID.eq(id)).fetchOne()?.toLearning()

    override fun findRequestedLearning(itemId: UUID): CollectionLearning? = dslContext.selectFrom(LN)
        .where(LN.ITEM_ID.eq(itemId), LN.STATUS.eq(LearningStatus.REQUESTED.name))
        .orderBy(LN.REQUESTED_AT)
        .limit(1)
        .forUpdate()
        .fetchOne()
        ?.toLearning()

    override fun findLearnings(programId: ProgramId, limit: Int): List<CollectionLearning> = dslContext.selectFrom(LN)
        .where(LN.PROGRAM_ID.eq(programId))
        .orderBy(LN.REQUESTED_AT.desc(), LN.ID.desc())
        .limit(limit)
        .fetch { it.toLearning() }

    override fun hasOpenLearning(programId: ProgramId): Boolean = dslContext.fetchExists(
        LN,
        LN.PROGRAM_ID.eq(programId),
        LN.STATUS.`in`(LearningStatus.REQUESTED.name, LearningStatus.RUNNING.name),
    )

    override fun claimLearning(now: OffsetDateTime): CollectionLearning? {
        val id = dslContext.select(LN.ID).from(LN)
            .where(LN.STATUS.eq(LearningStatus.REQUESTED.name))
            .orderBy(LN.REQUESTED_AT)
            .limit(1)
            .forUpdate()
            .skipLocked()
            .fetchOne(LN.ID) ?: return null
        dslContext.update(LN)
            .set(LN.STATUS, LearningStatus.RUNNING.name)
            .set(LN.STARTED_AT, now)
            .where(LN.ID.eq(id))
            .execute()
        return findLearning(id)
    }

    override fun failStaleLearnings(startedBefore: OffsetDateTime, now: OffsetDateTime): Int = dslContext.update(LN)
        .set(LN.STATUS, LearningStatus.FAILED.name)
        .set(LN.FINISHED_AT, now)
        .set(LN.ERROR, "배치가 끝을 알리지 않아 중단된 것으로 봄")
        .where(LN.STATUS.eq(LearningStatus.RUNNING.name), LN.STARTED_AT.lt(startedBefore))
        .execute()

    override fun findHints(programId: ProgramId): List<CollectionHint> =
        dslContext.selectFrom(H).where(H.PROGRAM_ID.eq(programId)).fetch { it.toHint() }

    override fun saveHint(hint: CollectionHint) {
        dslContext.insertInto(H)
            .set(H.PROGRAM_ID, hint.programId)
            .set(H.FIELD, hint.field.key)
            .set(H.BODY, hint.body)
            .set(H.COUNTED_FROM, hint.countedFrom)
            .set(H.DISMISSED_AT, hint.dismissedAt)
            .set(H.UPDATED_BY, hint.updatedBy)
            .set(H.UPDATED_AT, hint.updatedAt)
            .onConflict(H.PROGRAM_ID, H.FIELD)
            .doUpdate()
            .set(H.BODY, hint.body)
            .set(H.COUNTED_FROM, hint.countedFrom)
            .set(H.DISMISSED_AT, hint.dismissedAt)
            .set(H.UPDATED_BY, hint.updatedBy)
            .set(H.UPDATED_AT, hint.updatedAt)
            .execute()
    }

    private fun json(value: Any): JSONB = JSONB.valueOf(jsonMapper.writeValueAsString(value))

    private fun keys(fields: List<CollectedField>): Array<String?> = fields.map { it.key }.toTypedArray()

    private fun fields(keys: Array<String?>?): List<CollectedField> = keys.orEmpty().mapNotNull { key ->
        key?.let(CollectedField::ofKey)
    }

    @Suppress("UNCHECKED_CAST")
    private fun CollectionLearningsRecord.toLearning() = CollectionLearning(
        id = id!!,
        programId = programId!!,
        itemId = itemId!!,
        runId = runId,
        trigger = LearningTrigger.valueOf(trigger!!),
        status = LearningStatus.valueOf(status!!),
        fields = fields(fields),
        results = results?.let { jsonMapper.readValue(it.data(), LEARNED_FIELDS) },
        baseInstructionId = baseInstructionId,
        instructionId = instructionId,
        model = model,
        stats = stats?.let { jsonMapper.readValue(it.data(), Map::class.java) as Map<String, Any?> },
        error = error,
        requestedBy = requestedBy,
        requestedAt = requestedAt!!,
        startedAt = startedAt,
        finishedAt = finishedAt,
    )

    private fun CollectionHintsRecord.toHint() = CollectionHint(
        programId = programId!!,
        field = CollectedField.ofKey(field!!)!!,
        body = body,
        countedFrom = countedFrom,
        dismissedAt = dismissedAt,
        updatedBy = updatedBy,
        updatedAt = updatedAt!!,
    )

    private companion object {
        val LEARNED_FIELDS = object : TypeReference<List<LearnedField>>() {}
        val LN = COLLECTION_LEARNINGS
        val H = COLLECTION_HINTS
    }
}
