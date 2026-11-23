package io.wid.dearby.application.collection

import io.wid.dearby.application.collection.required.CollectionRepository
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.collection.CollectedActivity
import io.wid.dearby.domain.collection.CollectedField
import io.wid.dearby.domain.collection.CollectionItem
import io.wid.dearby.domain.collection.CollectionLabel
import io.wid.dearby.domain.collection.CollectionOptimization
import io.wid.dearby.domain.collection.ItemStatus
import io.wid.dearby.domain.collection.LabelVerdict
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

// 수집 결과의 확인 · 공개 · 정답 라벨(docs/api/collection.md "확인과 공개", "정답 라벨"). 운영자(ADMIN)만 부른다.
// 공개하기는 결과를 활동에 반영한다(새 기수면 활동을 만든다). 라벨은 결과마다 하나이고, 고친 칸이 있으면 이어진 활동에도 반영한다
@Service
class CollectionReviewService(
    private val repository: CollectionRepository,
    private val applier: CollectionApplier,
    private val programService: ProgramService,
    private val learningService: CollectionLearningService,
) {

    // comparison: 다시 수집한 결과를 같은 기수의 바로 앞 결과 · 앞서 정답을 남긴 라벨과 견준 것(앞 결과가 없으면 null)
    data class ItemView(
        val item: CollectionItem,
        val label: CollectionLabel?,
        val programName: String?,
        val comparison: Comparison? = null,
        val preview: CollectionApplier.ApplyPreview? = null,
    )

    // 앞 결과(previousItemId)와 원본 수집값이 다른 칸(changedFields), 앞서 정답을 남긴 칸이 이번에 맞았는지(corrections)
    data class Comparison(
        val previousItemId: UUID?,
        val previousRunId: UUID?,
        val changedFields: List<CollectedField>,
        val correctionLabelItemId: UUID?,
        val corrections: List<CorrectionCheck>,
    )

    // fixed: 이번 원본 수집값이 정답과 같음(스킬로 맞힘). autoCorrected: 원본은 틀렸지만 서버의 같은 실수 보정이 정답으로 바꿔 둠
    data class CorrectionCheck(
        val field: CollectedField,
        val fixed: Boolean,
        val autoCorrected: Boolean,
        val collected: Any?,
        val correct: Any?,
    )

    data class ItemPage(val items: List<ItemView>, val totalCount: Int)

    /**
     * @throws InvalidInputException page · size가 범위 밖일 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true)
    fun items(programId: ProgramId?, status: ItemStatus?, runId: UUID?, page: Int, size: Int): ItemPage {
        if (page < 0 || size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: page, size")
        val (items, total) = if (runId != null) {
            val all = repository.findItemsByRun(runId).filter { status == null || it.status == status }
            all.drop(page * size).take(size) to all.size
        } else {
            repository.findItems(programId, status, page.toLong() * size, size) to
                repository.countItems(programId, status)
        }
        return ItemPage(views(items), total)
    }

    /**
     * @throws NotFoundException 없는 결과일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun item(id: UUID): ItemView = views(listOf(repository.findItem(id) ?: throw itemNotFound(id))).single()

    /**
     * 확인 대기 결과를 활동에 반영한다(공개하기). 실패하면 그 이유를 결과에 적고 같은 오류로 답한다.
     * @throws NotFoundException 없는 결과일 때
     * @throws ConflictException 확인 대기가 아닐 때(ITEM_NOT_PENDING), 반영이 충돌할 때
     * @throws InvalidInputException 값이 활동 규칙에 맞지 않을 때
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    @Suppress("TooGenericExceptionCaught") // 반영이 왜 실패하든 이유를 결과에 적고 같은 오류로 답한다
    fun publish(id: UUID, operator: User): ItemView {
        val item = repository.findItem(id) ?: throw itemNotFound(id)
        if (item.status != ItemStatus.PENDING) throw notPending(id)
        try {
            applier.apply(item, operator, operator.id)
        } catch (e: RuntimeException) {
            repository.updateItem(item.copy(error = applier.reason(e)))
            throw e
        }
        return item(id)
    }

    /**
     * 확인 대기 결과를 버린다(활동에 반영하지 않는다). 라벨은 남는다.
     * @throws NotFoundException 없는 결과일 때
     * @throws ConflictException 확인 대기가 아닐 때(ITEM_NOT_PENDING)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun dismiss(id: UUID, operator: User): ItemView {
        val item = repository.findItemForUpdate(id) ?: throw itemNotFound(id)
        if (item.status != ItemStatus.PENDING) throw notPending(id)
        repository.updateItem(
            item.copy(status = ItemStatus.DISMISSED, decidedAt = CollectionActors.now(), decidedBy = operator.id),
        )
        return item(id)
    }

    /**
     * 정답 라벨을 남긴다(다시 부르면 바꾼다). correct는 운영자가 정한 정답 전체이고(없으면 원본 그대로), 원본과 다른 칸이 고친 칸이다
     * (서버가 채운 값을 그대로 둔 칸은 뺀다, correctedFields). 고친 칸이 있으면 CORRECTED이고 결과의 반영할 값에도 덮어쓴다. 이미 활동에 반영된 결과면 그 활동도 고친다.
     * 고친 칸이 없으면 markedCorrect일 때 CORRECT, 아니면 글 피드백(COMMENT, comment가 있어야 한다)이다.
     * @throws NotFoundException 없는 결과일 때
     * @throws InvalidInputException 정답이 활동 규칙에 맞지 않을 때, 아무것도 남기지 않을 때, 글이 2000자를 넘을 때
     * @throws ConflictException 활동에 반영하다 충돌할 때
     */
    @Throws(NotFoundException::class, InvalidInputException::class, ConflictException::class)
    fun label(
        id: UUID,
        correct: CollectedActivity?,
        markedCorrect: Boolean,
        comment: String?,
        operator: User,
    ): ItemView {
        val item = repository.findItem(id) ?: throw itemNotFound(id)
        val text = commentOf(comment)
        val answer = correct?.also { CollectedConversion.values(it, item.programId) } ?: item.collected
        val previous = repository.findLabel(id)
        val fields = correctedFields(item, answer, previous)
        val verdict = verdictOf(fields.isNotEmpty(), markedCorrect, text != null)
        // 이미 반영된 활동은 지난 라벨 뒤로 바뀐 칸만 다시 넣는다(같은 정답을 다시 저장해도 활동을 건드리지 않게)
        val changed = fields.filter { previous == null || previous.correct.normalized(it) != answer.normalized(it) }
        if (item.status == ItemStatus.APPLIED || item.status == ItemStatus.UNCHANGED) {
            applier.applyCorrections(item, answer, changed, operator)
        }
        val now = CollectionActors.now()
        repository.saveLabel(
            CollectionLabel(
                itemId = item.id,
                programId = item.programId,
                sourceUrl = item.sourceUrl,
                verdict = verdict,
                original = item.collected,
                correct = answer,
                correctedFields = fields,
                comment = text,
                labelledBy = operator.id,
                createdAt = previous?.createdAt ?: now,
                updatedAt = now,
            ),
        )
        if (fields.isNotEmpty()) repository.updateItem(item.copy(effective = item.effective.overlay(answer, fields)))
        // 새로 고친 칸은 방법 알아내기로(배치가 가져가 그 칸을 찾는 방법을 시리즈 지침에 넣는다)
        learningService.requestFromLabel(item, changed, operator.id)
        return item(id)
    }

    // 고친 칸: 원본 수집값과 정답이 다른 칸. 단 서버가 채운 값(새 기수의 공식 안내를 출처로 채운 것 등)을 운영자가 그대로 둔 칸은 뺀다:
    // 정답이 라벨 전 반영할 값(effective)과 같고, 그 값이 같은 실수 보정이나 이 결과의 지난 라벨에서 온 것이 아닌 칸.
    // 이 목록을 같은 실수 보정 · 방법 알아내기 요청 · 힌트의 틀린 횟수 · 일치율이 쓴다(docs "고친 칸")
    private fun correctedFields(
        item: CollectionItem,
        answer: CollectedActivity,
        previous: CollectionLabel?,
    ): List<CollectedField> = item.collected.differingFields(answer).filterNot { field ->
        answer.normalized(field) == item.effective.normalized(field) &&
            field !in item.autoCorrectedFields &&
            field !in previous?.correctedFields.orEmpty()
    }

    /**
     * 라벨을 지운다(활동에 반영한 값은 그대로다).
     * @throws NotFoundException 없는 결과이거나 라벨이 없을 때
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun deleteLabel(id: UUID) {
        if (!repository.deleteLabel(id)) throw NotFoundException("라벨을 찾을 수 없습니다", "Label not found: $id")
    }

    // 일치율 추이의 점 하나: 실행마다 라벨 단 결과의 칸별 일치(라벨 기준), 쓴 지침 판
    data class RunAccuracy(
        val runId: UUID,
        val runDate: LocalDate,
        val labelled: Int,
        val compared: Int,
        val correct: Int,
        val commonVersion: Int?,
        val programVersion: Int?,
    )

    data class Accuracy(val runs: List<RunAccuracy>, val optimizations: List<CollectionOptimization>)

    // 시리즈의 최근 실행 30개의 라벨 일치율과 최적화 실행들. programId가 없으면 공통 지침 최적화만
    @Transactional(readOnly = true)
    fun accuracy(programId: ProgramId?): Accuracy {
        val runs = if (programId == null) emptyList() else repository.findRuns(programId, 0, TREND_RUNS)
        val versions = mutableMapOf<UUID, Int?>()
        fun version(id: UUID?) = id?.let { versions.getOrPut(it) { repository.findInstruction(it)?.version } }
        val points = runs.mapNotNull { run ->
            val items = repository.findItemsByRun(run.id)
            val labels = repository.findLabels(items.map { it.id }).values.filter { it.verdict != LabelVerdict.COMMENT }
            if (labels.isEmpty()) return@mapNotNull null
            val scores = labels.map { it.fieldScore() }
            RunAccuracy(
                run.id,
                run.runDate,
                labels.size,
                scores.sumOf { it.first },
                scores.sumOf { it.second },
                version(run.commonInstructionId),
                version(run.programInstructionId),
            )
        }.reversed()
        val optimizations = repository.findOptimizations(programId, programId == null, TREND_RUNS).reversed()
        return Accuracy(points, optimizations)
    }

    private fun commentOf(comment: String?): String? {
        val text = comment?.trim()?.ifEmpty { null }
        if (text != null && text.length > CollectionLabel.COMMENT_MAX_LENGTH) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: comment")
        }
        return text
    }

    private fun verdictOf(corrected: Boolean, markedCorrect: Boolean, commented: Boolean) = when {
        corrected -> LabelVerdict.CORRECTED
        markedCorrect -> LabelVerdict.CORRECT
        commented -> LabelVerdict.COMMENT
        else -> throw InvalidInputException("요청 값이 올바르지 않습니다: correct, markedCorrect, comment")
    }

    // 결과 응답들(라벨 · 시리즈 이름 · 앞 결과와 견줌). 흐름 상태(CollectionLoopService)도 쓴다
    fun views(items: List<CollectionItem>): List<ItemView> {
        val labels = repository.findLabels(items.map { it.id })
        val programs = programService.find(items.map { it.programId }.distinct(), CollectionActors.seoulNow())
        return items.map {
            ItemView(it, labels[it.id], programs[it.programId]?.program?.name, comparison(it), applier.preview(it))
        }
    }

    private fun comparison(item: CollectionItem): Comparison? {
        val previous = repository.findPreviousItem(
            item.programId,
            item.nameKey,
            item.roundKey,
            item.createdAt,
            item.runId,
        )
        val label = repository.findPreviousCorrection(item.programId, item.nameKey, item.roundKey, item.createdAt)
        if (previous == null && label == null) return null
        return Comparison(
            previousItemId = previous?.id,
            previousRunId = previous?.runId,
            changedFields = previous?.collected?.looselyDifferingFields(item.collected).orEmpty(),
            correctionLabelItemId = label?.itemId,
            corrections = label?.correctedFields.orEmpty().map { field ->
                val fixed = item.collected.sameMeaning(field, label!!.correct)
                CorrectionCheck(
                    field = field,
                    fixed = fixed,
                    autoCorrected = !fixed && field in item.autoCorrectedFields,
                    collected = item.collected.value(field),
                    correct = label.correct.value(field),
                )
            },
        )
    }

    private fun itemNotFound(id: UUID) =
        NotFoundException("수집 결과를 찾을 수 없습니다", "Collection item not found: $id", "ITEM_NOT_FOUND")

    private fun notPending(id: UUID) =
        ConflictException("확인 대기 중인 결과가 아닙니다", "Item not pending: $id", "ITEM_NOT_PENDING")

    private companion object {
        const val MAX_PAGE_SIZE = 100
        const val TREND_RUNS = 30
    }
}
