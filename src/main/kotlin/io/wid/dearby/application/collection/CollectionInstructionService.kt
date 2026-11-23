package io.wid.dearby.application.collection

import io.wid.dearby.application.collection.required.CollectionRepository
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.collection.AccuracySplit
import io.wid.dearby.domain.collection.CollectionInstruction
import io.wid.dearby.domain.collection.CollectionItem
import io.wid.dearby.domain.collection.CollectionLabel
import io.wid.dearby.domain.collection.CollectionOptimization
import io.wid.dearby.domain.collection.CollectionSettings
import io.wid.dearby.domain.collection.FieldMethods
import io.wid.dearby.domain.collection.InstructionActivation
import io.wid.dearby.domain.collection.InstructionScope
import io.wid.dearby.domain.collection.InstructionSource
import io.wid.dearby.domain.collection.InstructionStatus
import io.wid.dearby.domain.collection.OptimizationStatus
import io.wid.dearby.domain.program.ProgramId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.util.UUID

// 수집 지침(스킬)의 판과 최적화(docs/api/collection.md "지침과 판", "지침 최적화").
// 지침은 공통(COMMON) · 시리즈(PROGRAM) 범위마다 판을 쌓고 적용 중인 판은 하나다. 적용 · 되돌리기는 판을 골라 적용하는 것이고 기록이 남는다.
// 최적화는 운영자가 요청하면 배치가 가져가(claim) 라벨 단 출처를 다시 수집해 일치율을 재고, 나아진 새 판만 후보(CANDIDATE)로 올린다
@Service
class CollectionInstructionService(
    private val repository: CollectionRepository,
    private val programService: ProgramService,
) {

    data class History(val versions: List<CollectionInstruction>, val activations: List<InstructionActivation>)

    data class DatasetLabel(
        val label: CollectionLabel,
        val item: CollectionItem?,
        val programName: String?,
        val sourceUrls: List<String>,
    )

    // 배치가 최적화에 쓰는 것: 고칠 범위의 지금 판(base), 함께 쓰는 판(공통 · 시리즈), 정답 라벨들
    data class Dataset(
        val optimization: CollectionOptimization,
        val scope: InstructionScope,
        val base: CollectionInstruction?,
        val common: CollectionInstruction?,
        val programInstructions: Map<ProgramId, CollectionInstruction>,
        val labels: List<DatasetLabel>,
    )

    /**
     * 범위의 모든 판(새 판 먼저)과 적용 기록.
     * @throws InvalidInputException 범위와 programId가 맞지 않을 때
     * @throws NotFoundException 없는 프로그램일 때
     */
    @Throws(InvalidInputException::class, NotFoundException::class)
    @Transactional(readOnly = true)
    fun history(scope: InstructionScope, programId: ProgramId?): History {
        requireScope(scope, programId)
        return History(
            repository.findInstructions(scope, programId),
            repository.findActivations(scope, programId, HISTORY),
        )
    }

    /**
     * @throws NotFoundException 없는 판일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun instruction(id: UUID): CollectionInstruction = repository.findInstruction(id) ?: throw instructionNotFound(id)

    /**
     * 운영자가 쓴 새 판. activate면 바로 적용한다.
     * @throws InvalidInputException 범위 · 본문 · 메모가 규칙에 맞지 않을 때
     * @throws NotFoundException 없는 프로그램일 때
     */
    @Throws(InvalidInputException::class, NotFoundException::class)
    @Transactional
    fun create(
        scope: InstructionScope,
        programId: ProgramId?,
        body: String,
        note: String?,
        activate: Boolean,
        by: UserId,
    ): CollectionInstruction {
        requireScope(scope, programId)
        val instruction = newVersion(scope, programId, body, note, InstructionSource.OPERATOR, null, by)
        return if (activate) activate(instruction.id, by) else instruction
    }

    /**
     * 판을 적용한다(후보 적용, 물러난 판으로 되돌리기). 지금 적용 중인 판은 물러난다(RETIRED). 이미 적용 중이면 그대로다.
     * @throws NotFoundException 없는 판일 때
     * @throws ConflictException 버린 판일 때(INSTRUCTION_DISCARDED)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun activate(id: UUID, by: UserId?): CollectionInstruction {
        val target = repository.findInstruction(id) ?: throw instructionNotFound(id)
        repository.lockInstructions(target.scope, target.programId)
        if (target.status == InstructionStatus.ACTIVE) return target
        if (target.status == InstructionStatus.DISCARDED) {
            throw ConflictException("버린 판은 적용할 수 없습니다", "Instruction discarded: $id", "INSTRUCTION_DISCARDED")
        }
        val now = CollectionActors.now()
        val previous = repository.findActiveInstruction(target.scope, target.programId)
        previous?.let { repository.updateInstructionStatus(it.id, InstructionStatus.RETIRED, it.activatedAt) }
        repository.updateInstructionStatus(id, InstructionStatus.ACTIVE, now)
        repository.createActivation(
            InstructionActivation(UUID.randomUUID(), id, previous?.id, by, now),
            target.scope,
            target.programId,
        )
        return repository.findInstruction(id)!!
    }

    /**
     * 방법 알아내기가 알아낸 칸별 방법을 시리즈 지침에 넣어 새 판(LEARNED)으로 만들고 바로 적용한다(적용 기록의 사람은 null).
     * 지금 판의 "칸별 찾는 방법" 절에서 그 칸만 더하거나 갈아 끼우고 나머지 글은 그대로 둔다(FieldMethods).
     * 바뀐 것이 없으면 지금 판을 돌려주고, 새 본문이 길이 한도를 넘으면 null.
     */
    @Transactional
    fun applyLearned(programId: ProgramId, methods: List<FieldMethods.Method>, note: String): CollectionInstruction? {
        repository.lockInstructions(InstructionScope.PROGRAM, programId)
        val active = repository.findActiveInstruction(InstructionScope.PROGRAM, programId)
        val body = FieldMethods.merge(active?.body, methods, CollectionActors.today().toString())
        return when {
            active != null && body == active.body.trim() -> active

            body.length > CollectionInstruction.BODY_MAX_LENGTH -> null

            else -> {
                val note = note.take(CollectionInstruction.NOTE_MAX_LENGTH)
                val created =
                    newVersion(InstructionScope.PROGRAM, programId, body, note, InstructionSource.LEARNED, null, null)
                activate(created.id, null)
            }
        }
    }

    /**
     * 후보를 버린다.
     * @throws NotFoundException 없는 판일 때
     * @throws ConflictException 후보가 아닐 때(INSTRUCTION_NOT_CANDIDATE)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun discard(id: UUID): CollectionInstruction {
        val target = repository.findInstruction(id) ?: throw instructionNotFound(id)
        if (target.status != InstructionStatus.CANDIDATE) {
            throw ConflictException("후보 판만 버릴 수 있습니다", "Instruction not candidate: $id", "INSTRUCTION_NOT_CANDIDATE")
        }
        repository.updateInstructionStatus(id, InstructionStatus.DISCARDED, null)
        return repository.findInstruction(id)!!
    }

    /**
     * 최적화를 요청한다. programId가 있으면 그 시리즈 지침을 그 시리즈의 라벨로, 없으면 공통 지침을 모든 시리즈의 라벨로 고친다.
     * @throws NotFoundException 없는 프로그램일 때
     * @throws ConflictException 정답 라벨이 없을 때(NO_LABELS), 같은 범위의 최적화가 이미 기다리거나 돌 때(OPTIMIZATION_IN_PROGRESS)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun requestOptimization(programId: ProgramId?, by: UserId): CollectionOptimization {
        programId?.let { programService.get(it, CollectionActors.COLLECTOR) }
        if (repository.countAnswerLabels(programId) == 0) {
            throw ConflictException("정답 라벨이 없어 최적화할 수 없습니다", "No answer labels: $programId", "NO_LABELS")
        }
        if (repository.hasOpenOptimization(programId)) {
            throw ConflictException(
                "이미 기다리거나 도는 최적화가 있습니다",
                "Optimization open: $programId",
                "OPTIMIZATION_IN_PROGRESS",
            )
        }
        val optimization = CollectionOptimization(
            id = UUID.randomUUID(),
            programId = programId,
            status = OptimizationStatus.REQUESTED,
            baseInstructionId = null,
            candidateInstructionId = null,
            labelCount = 0,
            trainCount = 0,
            holdoutCount = 0,
            fewLabels = false,
            baseline = null,
            candidate = null,
            note = null,
            error = null,
            requestedBy = by,
            requestedAt = CollectionActors.now(),
            startedAt = null,
            finishedAt = null,
        )
        repository.createOptimization(optimization)
        return optimization
    }

    // programId가 없으면 공통 지침 최적화만(common), 있으면 그 시리즈의 것만
    @Transactional(readOnly = true)
    fun optimizations(programId: ProgramId?): List<CollectionOptimization> =
        repository.findOptimizations(programId, programId == null, HISTORY)

    /**
     * @throws NotFoundException 없는 최적화일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun optimization(id: UUID): CollectionOptimization =
        repository.findOptimization(id) ?: throw optimizationNotFound(id)

    // 배치: 기다리는 최적화 하나를 가져가 데이터를 받는다. 없으면 null. 오래 RUNNING인 것은 먼저 FAILED로 닫는다
    @Transactional
    fun claim(): Dataset? {
        val now = CollectionActors.now()
        repository.failStaleOptimizations(now.minus(STALE_OPTIMIZATION), now)
        val claimed = repository.claimOptimization(now) ?: return null
        val scope = if (claimed.programId == null) InstructionScope.COMMON else InstructionScope.PROGRAM
        val base = repository.findActiveInstruction(scope, claimed.programId)
        val common = repository.findActiveInstruction(InstructionScope.COMMON, null)
        val labels = repository.findAnswerLabels(claimed.programId, MAX_LABELS)
        val programIds = labels.map { it.programId }.distinct()
        val programs = programService.find(programIds, CollectionActors.seoulNow())
        val optimization = claimed.copy(
            baseInstructionId = base?.id,
            labelCount = labels.size,
            fewLabels = labels.size < CollectionOptimization.MIN_LABELS_FOR_HOLDOUT,
        )
        repository.updateOptimization(optimization)
        return Dataset(
            optimization = optimization,
            scope = scope,
            base = base,
            common = common,
            programInstructions = repository.findActiveProgramInstructions(programIds),
            labels = labels.map { label ->
                DatasetLabel(
                    label,
                    repository.findItem(label.itemId),
                    programs[label.programId]?.program?.name,
                    (
                        repository.findSettings(
                            label.programId,
                        ) ?: CollectionSettings.default(label.programId)
                        ).sourceUrls,
                )
            },
        )
    }

    /**
     * 배치: 최적화 결과. 새 판이 학습용과(있으면) 확인용 모두에서 나아졌을 때만 후보 판을 만든다. 서버가 그 조건을 다시 본다.
     * @throws NotFoundException 없는 최적화일 때
     * @throws ConflictException 도는 중이 아닐 때(OPTIMIZATION_NOT_RUNNING)
     * @throws InvalidInputException status가 결과 값이 아니거나 FAILED가 아닌데 baseline이 없을 때
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    @Transactional
    fun finishOptimization(
        id: UUID,
        status: OptimizationStatus,
        baseline: AccuracySplit?,
        candidate: AccuracySplit?,
        candidateBody: String?,
        trainCount: Int,
        holdoutCount: Int,
        note: String?,
        error: String?,
    ): CollectionOptimization {
        val current = repository.findOptimization(id) ?: throw optimizationNotFound(id)
        if (current.status != OptimizationStatus.RUNNING) {
            throw ConflictException("도는 중인 최적화가 아닙니다", "Optimization not running: $id", "OPTIMIZATION_NOT_RUNNING")
        }
        if (status == OptimizationStatus.REQUESTED || status == OptimizationStatus.RUNNING) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: status")
        }
        val finished = current.copy(
            trainCount = trainCount.coerceAtLeast(0),
            holdoutCount = holdoutCount.coerceAtLeast(0),
            baseline = baseline,
            candidate = candidate,
            note = note?.take(NOTE_MAX_LENGTH),
            error = error?.take(NOTE_MAX_LENGTH),
            finishedAt = CollectionActors.now(),
        )
        val result = when {
            status == OptimizationStatus.FAILED -> finished.copy(status = OptimizationStatus.FAILED)
            else -> withCandidate(finished, status, candidateBody, note)
        }
        repository.updateOptimization(result)
        return result
    }

    // 후보 판: 배치가 후보라 했고 서버가 다시 봐도 나아졌을 때만 새 판을 만든다. 아니면 NO_IMPROVEMENT
    private fun withCandidate(
        finished: CollectionOptimization,
        status: OptimizationStatus,
        candidateBody: String?,
        note: String?,
    ): CollectionOptimization {
        val baseline = finished.baseline ?: throw InvalidInputException("요청 값이 올바르지 않습니다: baseline")
        val body = candidateBody?.trim()?.ifEmpty { null }
        val candidate = finished.candidate
        val improved = body != null && candidate != null && CollectionOptimization.improved(baseline, candidate)
        if (status != OptimizationStatus.CANDIDATE ||
            !improved
        ) {
            return finished.copy(status = OptimizationStatus.NO_IMPROVEMENT)
        }
        val scope = if (finished.programId == null) InstructionScope.COMMON else InstructionScope.PROGRAM
        val instruction =
            newVersion(scope, finished.programId, body!!, note, InstructionSource.OPTIMIZER, finished.id, null)
        return finished.copy(status = OptimizationStatus.CANDIDATE, candidateInstructionId = instruction.id)
    }

    private fun newVersion(
        scope: InstructionScope,
        programId: ProgramId?,
        body: String,
        note: String?,
        source: InstructionSource,
        optimizationId: UUID?,
        by: UserId?,
    ): CollectionInstruction {
        val text = body.replace("\r\n", "\n").trim()
        if (text.isEmpty() || text.length > CollectionInstruction.BODY_MAX_LENGTH) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: body")
        }
        val memo = note?.trim()?.ifEmpty { null }
        if (memo != null && memo.length > CollectionInstruction.NOTE_MAX_LENGTH) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: note")
        }
        repository.lockInstructions(scope, programId)
        val instruction = CollectionInstruction(
            id = UUID.randomUUID(),
            scope = scope,
            programId = programId,
            version = repository.nextInstructionVersion(scope, programId),
            body = text,
            status = InstructionStatus.CANDIDATE,
            source = source,
            baseId = repository.findActiveInstruction(scope, programId)?.id,
            optimizationId = optimizationId,
            note = memo,
            createdBy = by,
            createdAt = CollectionActors.now(),
            activatedAt = null,
        )
        repository.createInstruction(instruction)
        return instruction
    }

    private fun requireScope(scope: InstructionScope, programId: ProgramId?) {
        if ((scope == InstructionScope.COMMON) != (programId == null)) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: scope, programId")
        }
        programId?.let { programService.get(it, CollectionActors.COLLECTOR) }
    }

    private fun instructionNotFound(id: UUID) =
        NotFoundException("지침 판을 찾을 수 없습니다", "Instruction not found: $id", "INSTRUCTION_NOT_FOUND")

    private fun optimizationNotFound(id: UUID) =
        NotFoundException("최적화를 찾을 수 없습니다", "Optimization not found: $id", "OPTIMIZATION_NOT_FOUND")

    private companion object {
        const val HISTORY = 50
        const val MAX_LABELS = 40
        const val NOTE_MAX_LENGTH = 2000
        val STALE_OPTIMIZATION: Duration = Duration.ofHours(3)
    }
}
