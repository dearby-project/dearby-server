package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.CollectionInstructionsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.CollectionItemsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.CollectionLabelsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.CollectionOptimizationsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.CollectionRunsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.CollectionSettingsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.COLLECTION_IMPORT_RUNS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.COLLECTION_INSTRUCTIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.COLLECTION_INSTRUCTION_ACTIVATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.COLLECTION_ITEMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.COLLECTION_LABELS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.COLLECTION_LEARNINGS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.COLLECTION_OPTIMIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.COLLECTION_RUNS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.COLLECTION_SETTINGS
import io.wid.dearby.application.collection.required.CollectionRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.collection.AccuracySplit
import io.wid.dearby.domain.collection.CollectedActivity
import io.wid.dearby.domain.collection.CollectedField
import io.wid.dearby.domain.collection.CollectionInstruction
import io.wid.dearby.domain.collection.CollectionItem
import io.wid.dearby.domain.collection.CollectionLabel
import io.wid.dearby.domain.collection.CollectionOptimization
import io.wid.dearby.domain.collection.CollectionRun
import io.wid.dearby.domain.collection.CollectionSettings
import io.wid.dearby.domain.collection.InstructionActivation
import io.wid.dearby.domain.collection.InstructionScope
import io.wid.dearby.domain.collection.InstructionSource
import io.wid.dearby.domain.collection.InstructionStatus
import io.wid.dearby.domain.collection.ItemKind
import io.wid.dearby.domain.collection.ItemStatus
import io.wid.dearby.domain.collection.LabelVerdict
import io.wid.dearby.domain.collection.LearningStatus
import io.wid.dearby.domain.collection.OptimizationStatus
import io.wid.dearby.domain.collection.RunStatus
import io.wid.dearby.domain.collection.RunTrigger
import io.wid.dearby.domain.program.ProgramId
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.impl.DSL
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

// 자동 수집의 표들(V84). 수집한 값 · 정답 · 일치율은 jsonb에 올라온 모양 그대로 둔다(CollectedActivity, AccuracySplit)
@Repository
@Suppress("TooManyFunctions") // CollectionRepository의 함수마다 하나다
class JooqCollectionRepository(private val dslContext: DSLContext, private val jsonMapper: JsonMapper) :
    CollectionRepository {

    override fun findSettings(programId: ProgramId): CollectionSettings? =
        dslContext.selectFrom(S).where(S.PROGRAM_ID.eq(programId)).fetchOne()?.toSettings()

    override fun saveSettings(settings: CollectionSettings, updatedBy: UserId?) {
        dslContext.insertInto(S)
            .set(S.PROGRAM_ID, settings.programId)
            .set(S.ENABLED, settings.enabled)
            .set(S.INTERVAL_DAYS, settings.intervalDays)
            .set(S.SOURCE_URLS, settings.sourceUrls.toTypedArray<String?>())
            .set(S.AUTO_PUBLISH, settings.autoPublish)
            .set(S.REQUESTED_AT, settings.requestedAt)
            .set(S.UPDATED_AT, settings.updatedAt ?: OffsetDateTime.now())
            .set(S.UPDATED_BY, updatedBy)
            .onConflict(S.PROGRAM_ID)
            .doUpdate()
            .set(S.ENABLED, settings.enabled)
            .set(S.INTERVAL_DAYS, settings.intervalDays)
            .set(S.SOURCE_URLS, settings.sourceUrls.toTypedArray<String?>())
            .set(S.AUTO_PUBLISH, settings.autoPublish)
            .set(S.UPDATED_AT, settings.updatedAt ?: OffsetDateTime.now())
            .set(S.UPDATED_BY, updatedBy)
            .execute()
    }

    override fun findAllSettings(): List<CollectionSettings> = dslContext.selectFrom(S).fetch { it.toSettings() }

    override fun setRequested(programId: ProgramId, at: OffsetDateTime?) {
        dslContext.update(S).set(S.REQUESTED_AT, at).where(S.PROGRAM_ID.eq(programId)).execute()
    }

    // 운영자 요청(MANUAL): 요청이 있고 도는 실행 · 열린 방법 알아내기가 없으면(하루 한 번에 걸리지 않는다, V93).
    // 정기(SCHEDULE): 켰고 오늘 실행이 아예 없고(실패한 날은 다음 날 다시) 마지막 성공에서 주기가 지났으면
    override fun findDue(today: LocalDate, manualOnly: Boolean): List<Pair<ProgramId, RunTrigger>> {
        val ranToday: Condition = DSL.exists(
            DSL.selectOne().from(R).where(R.PROGRAM_ID.eq(S.PROGRAM_ID), R.RUN_DATE.eq(today)),
        )
        val running: Condition = DSL.exists(
            DSL.selectOne().from(R).where(R.PROGRAM_ID.eq(S.PROGRAM_ID), R.STATUS.eq(RunStatus.RUNNING.name)),
        )
        val learning: Condition = DSL.exists(
            DSL.selectOne().from(LN).where(
                LN.PROGRAM_ID.eq(S.PROGRAM_ID),
                LN.STATUS.`in`(LearningStatus.REQUESTED.name, LearningStatus.RUNNING.name),
            ),
        )
        val intervalPassed = DSL.condition(
            "coalesce((select max(r.run_date) from collection_runs r " +
                "where r.program_id = collection_settings.program_id and r.status = 'SUCCEEDED'), " +
                "date '1900-01-01') + collection_settings.interval_days <= {0}",
            DSL.value(today),
        )
        val manual = S.REQUESTED_AT.isNotNull.and(DSL.not(running)).and(DSL.not(learning))
        val schedule = S.REQUESTED_AT.isNull.and(S.ENABLED.isTrue).and(DSL.not(ranToday)).and(intervalPassed)
        return dslContext.select(S.PROGRAM_ID, S.REQUESTED_AT).from(S)
            .where(if (manualOnly) manual else manual.or(schedule))
            .orderBy(S.REQUESTED_AT.asc().nullsLast(), S.PROGRAM_ID)
            .fetch { it[S.PROGRAM_ID]!! to if (it[S.REQUESTED_AT] != null) RunTrigger.MANUAL else RunTrigger.SCHEDULE }
    }

    override fun hasRunningRun(programId: ProgramId): Boolean =
        dslContext.fetchExists(R, R.PROGRAM_ID.eq(programId), R.STATUS.eq(RunStatus.RUNNING.name))

    override fun countManualRuns(programId: ProgramId, date: LocalDate): Int = dslContext.fetchCount(
        R,
        R.PROGRAM_ID.eq(programId),
        R.RUN_DATE.eq(date),
        R.TRIGGER.eq(RunTrigger.MANUAL.name),
        R.STATUS.ne(RunStatus.FAILED.name),
    )

    override fun failStaleRuns(startedBefore: OffsetDateTime, now: OffsetDateTime): Int = dslContext.update(R)
        .set(R.STATUS, RunStatus.FAILED.name)
        .set(R.FINISHED_AT, now)
        .set(R.ERROR, "배치가 끝을 알리지 않아 중단된 것으로 봄")
        .where(R.STATUS.eq(RunStatus.RUNNING.name), R.STARTED_AT.lt(startedBefore))
        .execute()

    override fun createRun(run: CollectionRun): Boolean = try {
        dslContext.insertInto(R)
            .set(R.ID, run.id)
            .set(R.PROGRAM_ID, run.programId)
            .set(R.RUN_DATE, run.runDate)
            .set(R.TRIGGER, run.trigger.name)
            .set(R.STATUS, run.status.name)
            .set(R.STARTED_AT, run.startedAt)
            .set(R.MODEL, run.model)
            .set(R.COMMON_INSTRUCTION_ID, run.commonInstructionId)
            .set(R.PROGRAM_INSTRUCTION_ID, run.programInstructionId)
            .execute() == 1
    } catch (_: DuplicateKeyException) {
        false
    }

    override fun findRun(id: UUID): CollectionRun? = dslContext.selectFrom(R).where(R.ID.eq(id)).fetchOne()?.toRun()

    override fun updateRun(run: CollectionRun) {
        dslContext.update(R)
            .set(R.STATUS, run.status.name)
            .set(R.FINISHED_AT, run.finishedAt)
            .set(R.FOUND_COUNT, run.foundCount)
            .set(R.REJECTED_COUNT, run.rejectedCount)
            .set(R.ERROR, run.error)
            .set(R.STATS, run.stats?.let { JSONB.valueOf(jsonMapper.writeValueAsString(it)) })
            .where(R.ID.eq(run.id))
            .execute()
    }

    override fun findRuns(programId: ProgramId?, offset: Long, limit: Int): List<CollectionRun> =
        dslContext.selectFrom(R)
            .where(programId?.let { R.PROGRAM_ID.eq(it) } ?: DSL.noCondition())
            .orderBy(R.STARTED_AT.desc(), R.ID.desc())
            .limit(limit)
            .offset(offset)
            .fetch { it.toRun() }

    override fun countRuns(programId: ProgramId?): Int =
        dslContext.fetchCount(R, programId?.let { R.PROGRAM_ID.eq(it) } ?: DSL.noCondition())

    override fun findLatestRuns(programIds: Collection<ProgramId>): Map<ProgramId, CollectionRun> {
        if (programIds.isEmpty()) return emptyMap()
        return dslContext.select(R.asterisk()).distinctOn(R.PROGRAM_ID).from(R)
            .where(R.PROGRAM_ID.`in`(programIds))
            .orderBy(R.PROGRAM_ID, R.STARTED_AT.desc())
            .fetchInto(R)
            .map { it.toRun() }
            .associateBy { it.programId }
    }

    override fun createItem(item: CollectionItem) {
        dslContext.insertInto(I)
            .set(I.ID, item.id)
            .set(I.RUN_ID, item.runId)
            .set(I.PROGRAM_ID, item.programId)
            .set(I.ACTIVITY_ID, item.activityId)
            .set(I.KIND, item.kind.name)
            .set(I.STATUS, item.status.name)
            .set(I.ROUND_KEY, item.roundKey)
            .set(I.NAME_KEY, item.nameKey)
            .set(I.NAME, item.name)
            .set(I.SOURCE_URL, item.sourceUrl)
            .set(I.EVIDENCE_QUOTE, item.evidenceQuote)
            .set(I.COLLECTED, json(item.collected))
            .set(I.EFFECTIVE, json(item.effective))
            .set(I.AUTO_CORRECTED_FIELDS, keys(item.autoCorrectedFields))
            .set(I.ERROR, item.error)
            .set(I.COLLECTED_AT, item.collectedAt)
            .set(I.CREATED_AT, item.createdAt)
            .set(I.DECIDED_AT, item.decidedAt)
            .set(I.DECIDED_BY, item.decidedBy)
            .set(I.EVIDENCE_VERIFIED, item.evidenceVerified)
            .execute()
    }

    override fun updateItem(item: CollectionItem) {
        dslContext.update(I)
            .set(I.ACTIVITY_ID, item.activityId)
            .set(I.STATUS, item.status.name)
            .set(I.EFFECTIVE, json(item.effective))
            .set(I.ERROR, item.error)
            .set(I.DECIDED_AT, item.decidedAt)
            .set(I.DECIDED_BY, item.decidedBy)
            .where(I.ID.eq(item.id))
            .execute()
    }

    override fun findItem(id: UUID): CollectionItem? = dslContext.selectFrom(I).where(I.ID.eq(id)).fetchOne()?.toItem()

    override fun findItemForUpdate(id: UUID): CollectionItem? =
        dslContext.selectFrom(I).where(I.ID.eq(id)).forUpdate().fetchOne()?.toItem()

    override fun findItemsByRun(runId: UUID): List<CollectionItem> =
        dslContext.selectFrom(I).where(I.RUN_ID.eq(runId)).orderBy(I.CREATED_AT, I.ID).fetch { it.toItem() }

    override fun findItems(programId: ProgramId?, status: ItemStatus?, offset: Long, limit: Int): List<CollectionItem> =
        dslContext.selectFrom(I)
            .where(itemCondition(programId, status))
            .orderBy(I.CREATED_AT.desc(), I.ID.desc())
            .limit(limit)
            .offset(offset)
            .fetch { it.toItem() }

    override fun countItems(programId: ProgramId?, status: ItemStatus?): Int =
        dslContext.fetchCount(I, itemCondition(programId, status))

    override fun countItemsByRun(runIds: Collection<UUID>): Map<UUID, Map<ItemStatus, Int>> {
        if (runIds.isEmpty()) return emptyMap()
        return dslContext.select(I.RUN_ID, I.STATUS, DSL.count()).from(I)
            .where(I.RUN_ID.`in`(runIds))
            .groupBy(I.RUN_ID, I.STATUS)
            .fetch()
            .groupBy({ it.value1()!! }, { ItemStatus.valueOf(it.value2()!!) to it.value3() })
            .mapValues { (_, counts) -> counts.toMap() }
    }

    override fun countPendingByProgram(programIds: Collection<ProgramId>): Map<ProgramId, Int> {
        if (programIds.isEmpty()) return emptyMap()
        return dslContext.select(I.PROGRAM_ID, DSL.count()).from(I)
            .where(I.PROGRAM_ID.`in`(programIds), I.STATUS.eq(ItemStatus.PENDING.name))
            .groupBy(I.PROGRAM_ID)
            .fetch { it.value1()!! to it.value2() }
            .toMap()
    }

    override fun findPendingByKeys(programId: ProgramId, nameKey: String, roundKey: String?): List<CollectionItem> =
        dslContext.selectFrom(I)
            .where(I.PROGRAM_ID.eq(programId), I.STATUS.eq(ItemStatus.PENDING.name), sameRound(nameKey, roundKey))
            .forUpdate()
            .fetch { it.toItem() }

    override fun findLinkedActivity(programId: ProgramId, nameKey: String, roundKey: String?): ActivityId? =
        dslContext.select(I.ACTIVITY_ID).from(I)
            .where(I.PROGRAM_ID.eq(programId), I.ACTIVITY_ID.isNotNull, sameRound(nameKey, roundKey))
            .orderBy(I.CREATED_AT.desc())
            .limit(1)
            .fetchOne(I.ACTIVITY_ID)

    override fun findPreviousItem(
        programId: ProgramId,
        nameKey: String,
        roundKey: String?,
        before: OffsetDateTime,
        runId: UUID,
    ): CollectionItem? = dslContext.selectFrom(I)
        .where(I.PROGRAM_ID.eq(programId), sameRound(nameKey, roundKey), I.CREATED_AT.lt(before), I.RUN_ID.ne(runId))
        .orderBy(I.CREATED_AT.desc(), I.ID.desc())
        .limit(1)
        .fetchOne()
        ?.toItem()

    override fun findPreviousCorrection(
        programId: ProgramId,
        nameKey: String,
        roundKey: String?,
        before: OffsetDateTime,
    ): CollectionLabel? = dslContext.select(L.asterisk()).from(L).join(I).on(I.ID.eq(L.ITEM_ID))
        .where(
            L.PROGRAM_ID.eq(programId),
            L.VERDICT.eq(LabelVerdict.CORRECTED.name),
            sameRound(nameKey, roundKey),
            I.CREATED_AT.lt(before),
        )
        .orderBy(L.UPDATED_AT.desc())
        .limit(1)
        .fetchOneInto(L)
        ?.toLabel()

    override fun findCorrectedLabels(programId: ProgramId, limit: Int): List<CollectionLabel> = dslContext.selectFrom(L)
        .where(L.PROGRAM_ID.eq(programId), L.VERDICT.eq(LabelVerdict.CORRECTED.name))
        .orderBy(L.UPDATED_AT.desc())
        .limit(limit)
        .fetch { it.toLabel() }

    override fun findLabel(itemId: UUID): CollectionLabel? =
        dslContext.selectFrom(L).where(L.ITEM_ID.eq(itemId)).fetchOne()?.toLabel()

    override fun findLabels(itemIds: Collection<UUID>): Map<UUID, CollectionLabel> {
        if (itemIds.isEmpty()) return emptyMap()
        return dslContext.selectFrom(L).where(L.ITEM_ID.`in`(itemIds)).fetch { it.toLabel() }.associateBy { it.itemId }
    }

    override fun saveLabel(label: CollectionLabel) {
        dslContext.insertInto(L)
            .set(L.ITEM_ID, label.itemId)
            .set(L.PROGRAM_ID, label.programId)
            .set(L.SOURCE_URL, label.sourceUrl)
            .set(L.VERDICT, label.verdict.name)
            .set(L.ORIGINAL, json(label.original))
            .set(L.CORRECT, json(label.correct))
            .set(L.CORRECTED_FIELDS, keys(label.correctedFields))
            .set(L.COMMENT, label.comment)
            .set(L.LABELLED_BY, label.labelledBy)
            .set(L.CREATED_AT, label.createdAt)
            .set(L.UPDATED_AT, label.updatedAt)
            .onConflict(L.ITEM_ID)
            .doUpdate()
            .set(L.VERDICT, label.verdict.name)
            .set(L.CORRECT, json(label.correct))
            .set(L.CORRECTED_FIELDS, keys(label.correctedFields))
            .set(L.COMMENT, label.comment)
            .set(L.LABELLED_BY, label.labelledBy)
            .set(L.UPDATED_AT, label.updatedAt)
            .execute()
    }

    override fun deleteLabel(itemId: UUID): Boolean =
        dslContext.deleteFrom(L).where(L.ITEM_ID.eq(itemId)).execute() == 1

    override fun findRecentLabels(programId: ProgramId, limit: Int): List<CollectionLabel> = dslContext.selectFrom(L)
        .where(L.PROGRAM_ID.eq(programId))
        .orderBy(L.UPDATED_AT.desc())
        .limit(limit)
        .fetch { it.toLabel() }

    override fun findLabelsByKeys(programId: ProgramId, nameKey: String, roundKey: String?): List<CollectionLabel> =
        dslContext.select(L.asterisk()).from(L).join(I).on(I.ID.eq(L.ITEM_ID))
            .where(L.PROGRAM_ID.eq(programId), sameRound(nameKey, roundKey))
            .fetchInto(L)
            .map { it.toLabel() }

    override fun findAnswerLabels(programId: ProgramId?, limit: Int): List<CollectionLabel> = dslContext.selectFrom(L)
        .where(answerLabels(programId))
        .orderBy(L.UPDATED_AT.desc())
        .limit(limit)
        .fetch { it.toLabel() }

    override fun countAnswerLabels(programId: ProgramId?): Int = dslContext.fetchCount(L, answerLabels(programId))

    override fun lockInstructions(scope: InstructionScope, programId: ProgramId?) {
        dslContext.execute("select pg_advisory_xact_lock(hashtext({0}))", "collection_instructions:$scope:$programId")
    }

    override fun findActiveInstruction(scope: InstructionScope, programId: ProgramId?): CollectionInstruction? =
        dslContext.selectFrom(N)
            .where(inScope(scope, programId), N.STATUS.eq(InstructionStatus.ACTIVE.name))
            .fetchOne()
            ?.toInstruction()

    override fun findActiveProgramInstructions(
        programIds: Collection<ProgramId>,
    ): Map<ProgramId, CollectionInstruction> {
        if (programIds.isEmpty()) return emptyMap()
        return dslContext.selectFrom(N)
            .where(
                N.SCOPE.eq(InstructionScope.PROGRAM.name),
                N.PROGRAM_ID.`in`(programIds),
                N.STATUS.eq(InstructionStatus.ACTIVE.name),
            )
            .fetch { it.toInstruction() }
            .associateBy { it.programId!! }
    }

    override fun findInstruction(id: UUID): CollectionInstruction? =
        dslContext.selectFrom(N).where(N.ID.eq(id)).fetchOne()?.toInstruction()

    override fun findInstructions(scope: InstructionScope, programId: ProgramId?): List<CollectionInstruction> =
        dslContext.selectFrom(N).where(inScope(scope, programId)).orderBy(N.VERSION.desc()).fetch { it.toInstruction() }

    override fun nextInstructionVersion(scope: InstructionScope, programId: ProgramId?): Int =
        (dslContext.select(DSL.max(N.VERSION)).from(N).where(inScope(scope, programId)).fetchOne()?.value1() ?: 0) + 1

    override fun createInstruction(instruction: CollectionInstruction) {
        dslContext.insertInto(N)
            .set(N.ID, instruction.id)
            .set(N.SCOPE, instruction.scope.name)
            .set(N.PROGRAM_ID, instruction.programId)
            .set(N.VERSION, instruction.version)
            .set(N.BODY, instruction.body)
            .set(N.STATUS, instruction.status.name)
            .set(N.SOURCE, instruction.source.name)
            .set(N.BASE_ID, instruction.baseId)
            .set(N.OPTIMIZATION_ID, instruction.optimizationId)
            .set(N.NOTE, instruction.note)
            .set(N.CREATED_BY, instruction.createdBy)
            .set(N.CREATED_AT, instruction.createdAt)
            .set(N.ACTIVATED_AT, instruction.activatedAt)
            .execute()
    }

    override fun updateInstructionStatus(id: UUID, status: InstructionStatus, activatedAt: OffsetDateTime?) {
        dslContext.update(N).set(N.STATUS, status.name).set(N.ACTIVATED_AT, activatedAt).where(N.ID.eq(id)).execute()
    }

    override fun createActivation(activation: InstructionActivation, scope: InstructionScope, programId: ProgramId?) {
        dslContext.insertInto(A)
            .set(A.ID, activation.id)
            .set(A.INSTRUCTION_ID, activation.instructionId)
            .set(A.PREVIOUS_ID, activation.previousId)
            .set(A.SCOPE, scope.name)
            .set(A.PROGRAM_ID, programId)
            .set(A.ACTIVATED_BY, activation.activatedBy)
            .set(A.ACTIVATED_AT, activation.activatedAt)
            .execute()
    }

    override fun findActivations(
        scope: InstructionScope,
        programId: ProgramId?,
        limit: Int,
    ): List<InstructionActivation> = dslContext.selectFrom(A)
        .where(A.SCOPE.eq(scope.name), A.PROGRAM_ID.isNotDistinctFrom(programId))
        .orderBy(A.ACTIVATED_AT.desc())
        .limit(limit)
        .fetch {
            InstructionActivation(it.id!!, it.instructionId!!, it.previousId, it.activatedBy, it.activatedAt!!)
        }

    override fun createOptimization(optimization: CollectionOptimization) {
        dslContext.insertInto(O)
            .set(O.ID, optimization.id)
            .set(O.PROGRAM_ID, optimization.programId)
            .set(O.STATUS, optimization.status.name)
            .set(O.REQUESTED_BY, optimization.requestedBy)
            .set(O.REQUESTED_AT, optimization.requestedAt)
            .execute()
    }

    override fun findOptimization(id: UUID): CollectionOptimization? =
        dslContext.selectFrom(O).where(O.ID.eq(id)).fetchOne()?.toOptimization()

    override fun findOptimizations(programId: ProgramId?, common: Boolean, limit: Int): List<CollectionOptimization> =
        dslContext.selectFrom(O)
            .where(
                when {
                    programId != null -> O.PROGRAM_ID.eq(programId)
                    common -> O.PROGRAM_ID.isNull
                    else -> DSL.noCondition()
                },
            )
            .orderBy(O.REQUESTED_AT.desc())
            .limit(limit)
            .fetch { it.toOptimization() }

    override fun hasOpenOptimization(programId: ProgramId?): Boolean = dslContext.fetchExists(
        O,
        O.PROGRAM_ID.isNotDistinctFrom(programId),
        O.STATUS.`in`(OptimizationStatus.REQUESTED.name, OptimizationStatus.RUNNING.name),
    )

    override fun claimOptimization(now: OffsetDateTime): CollectionOptimization? {
        val id = dslContext.select(O.ID).from(O)
            .where(O.STATUS.eq(OptimizationStatus.REQUESTED.name))
            .orderBy(O.REQUESTED_AT)
            .limit(1)
            .forUpdate()
            .skipLocked()
            .fetchOne(O.ID) ?: return null
        dslContext.update(O)
            .set(O.STATUS, OptimizationStatus.RUNNING.name)
            .set(O.STARTED_AT, now)
            .where(O.ID.eq(id))
            .execute()
        return findOptimization(id)
    }

    override fun updateOptimization(optimization: CollectionOptimization) {
        dslContext.update(O)
            .set(O.STATUS, optimization.status.name)
            .set(O.BASE_INSTRUCTION_ID, optimization.baseInstructionId)
            .set(O.CANDIDATE_INSTRUCTION_ID, optimization.candidateInstructionId)
            .set(O.LABEL_COUNT, optimization.labelCount)
            .set(O.TRAIN_COUNT, optimization.trainCount)
            .set(O.HOLDOUT_COUNT, optimization.holdoutCount)
            .set(O.FEW_LABELS, optimization.fewLabels)
            .set(O.BASELINE, optimization.baseline?.let(::json))
            .set(O.CANDIDATE, optimization.candidate?.let(::json))
            .set(O.NOTE, optimization.note)
            .set(O.ERROR, optimization.error)
            .set(O.FINISHED_AT, optimization.finishedAt)
            .where(O.ID.eq(optimization.id))
            .execute()
    }

    override fun failStaleOptimizations(startedBefore: OffsetDateTime, now: OffsetDateTime): Int = dslContext.update(O)
        .set(O.STATUS, OptimizationStatus.FAILED.name)
        .set(O.FINISHED_AT, now)
        .set(O.ERROR, "배치가 끝을 알리지 않아 중단된 것으로 봄")
        .where(O.STATUS.eq(OptimizationStatus.RUNNING.name), O.STARTED_AT.lt(startedBefore))
        .execute()

    override fun findUnappliedImportRuns(): List<UUID> = dslContext.select(G.RUN_ID).from(G)
        .where(G.APPLIED_AT.isNull)
        .orderBy(G.CREATED_AT, G.RUN_ID)
        .fetch { it.value1()!! }

    override fun markImportRunApplied(runId: UUID, at: OffsetDateTime) {
        dslContext.update(G).set(G.APPLIED_AT, at).where(G.RUN_ID.eq(runId)).execute()
    }

    // 같은 기수: 이름 키가 같거나, 기수 키가 있으면 기수 키가 같다
    private fun sameRound(nameKey: String, roundKey: String?): Condition =
        I.NAME_KEY.eq(nameKey).or(roundKey?.let { I.ROUND_KEY.eq(it) } ?: DSL.noCondition())

    private fun itemCondition(programId: ProgramId?, status: ItemStatus?): Condition =
        (programId?.let { I.PROGRAM_ID.eq(it) } ?: DSL.noCondition())
            .and(status?.let { I.STATUS.eq(it.name) } ?: DSL.noCondition())

    private fun answerLabels(programId: ProgramId?): Condition =
        L.VERDICT.`in`(LabelVerdict.CORRECT.name, LabelVerdict.CORRECTED.name)
            .and(programId?.let { L.PROGRAM_ID.eq(it) } ?: DSL.noCondition())

    private fun inScope(scope: InstructionScope, programId: ProgramId?): Condition =
        N.SCOPE.eq(scope.name).and(N.PROGRAM_ID.isNotDistinctFrom(programId))

    private fun json(value: Any): JSONB = JSONB.valueOf(jsonMapper.writeValueAsString(value))

    private fun activityOf(json: JSONB?): CollectedActivity =
        jsonMapper.readValue(json!!.data(), CollectedActivity::class.java)

    private fun accuracyOf(json: JSONB?): AccuracySplit? = json?.let {
        jsonMapper.readValue(it.data(), AccuracySplit::class.java)
    }

    private fun keys(fields: List<CollectedField>): Array<String?> = fields.map { it.key }.toTypedArray()

    private fun fields(keys: Array<String?>?): List<CollectedField> = keys.orEmpty().mapNotNull { key ->
        key?.let(CollectedField::ofKey)
    }

    private fun CollectionSettingsRecord.toSettings() = CollectionSettings(
        programId = programId!!,
        enabled = enabled!!,
        intervalDays = intervalDays!!,
        sourceUrls = sourceUrls.orEmpty().filterNotNull(),
        autoPublish = autoPublish!!,
        requestedAt = requestedAt,
        updatedAt = updatedAt,
    )

    @Suppress("UNCHECKED_CAST")
    private fun CollectionRunsRecord.toRun() = CollectionRun(
        id = id!!,
        programId = programId!!,
        runDate = runDate!!,
        trigger = RunTrigger.valueOf(trigger!!),
        status = RunStatus.valueOf(status!!),
        startedAt = startedAt!!,
        finishedAt = finishedAt,
        foundCount = foundCount!!,
        rejectedCount = rejectedCount!!,
        error = error,
        model = model,
        commonInstructionId = commonInstructionId,
        programInstructionId = programInstructionId,
        stats = stats?.let { jsonMapper.readValue(it.data(), Map::class.java) as Map<String, Any?> },
    )

    private fun CollectionItemsRecord.toItem() = CollectionItem(
        id = id!!,
        runId = runId!!,
        programId = programId!!,
        activityId = activityId,
        kind = ItemKind.valueOf(kind!!),
        status = ItemStatus.valueOf(status!!),
        roundKey = roundKey,
        nameKey = nameKey!!,
        name = name!!,
        sourceUrl = sourceUrl!!,
        evidenceQuote = evidenceQuote,
        collected = activityOf(collected),
        effective = activityOf(effective),
        autoCorrectedFields = fields(autoCorrectedFields),
        error = error,
        collectedAt = collectedAt!!,
        createdAt = createdAt!!,
        decidedAt = decidedAt,
        decidedBy = decidedBy,
        evidenceVerified = evidenceVerified,
    )

    private fun CollectionLabelsRecord.toLabel() = CollectionLabel(
        itemId = itemId!!,
        programId = programId!!,
        sourceUrl = sourceUrl!!,
        verdict = LabelVerdict.valueOf(verdict!!),
        original = activityOf(original),
        correct = activityOf(correct),
        correctedFields = fields(correctedFields),
        comment = comment,
        labelledBy = labelledBy,
        createdAt = createdAt!!,
        updatedAt = updatedAt!!,
    )

    private fun CollectionInstructionsRecord.toInstruction() = CollectionInstruction(
        id = id!!,
        scope = InstructionScope.valueOf(scope!!),
        programId = programId,
        version = version!!,
        body = body!!,
        status = InstructionStatus.valueOf(status!!),
        source = InstructionSource.valueOf(source!!),
        baseId = baseId,
        optimizationId = optimizationId,
        note = note,
        createdBy = createdBy,
        createdAt = createdAt!!,
        activatedAt = activatedAt,
    )

    private fun CollectionOptimizationsRecord.toOptimization() = CollectionOptimization(
        id = id!!,
        programId = programId,
        status = OptimizationStatus.valueOf(status!!),
        baseInstructionId = baseInstructionId,
        candidateInstructionId = candidateInstructionId,
        labelCount = labelCount!!,
        trainCount = trainCount!!,
        holdoutCount = holdoutCount!!,
        fewLabels = fewLabels!!,
        baseline = accuracyOf(baseline),
        candidate = accuracyOf(candidate),
        note = note,
        error = error,
        requestedBy = requestedBy,
        requestedAt = requestedAt!!,
        startedAt = startedAt,
        finishedAt = finishedAt,
    )

    private companion object {
        val LN = COLLECTION_LEARNINGS
        val S = COLLECTION_SETTINGS
        val R = COLLECTION_RUNS
        val I = COLLECTION_ITEMS
        val L = COLLECTION_LABELS
        val N = COLLECTION_INSTRUCTIONS
        val A = COLLECTION_INSTRUCTION_ACTIVATIONS
        val O = COLLECTION_OPTIMIZATIONS
        val G = COLLECTION_IMPORT_RUNS
    }
}
