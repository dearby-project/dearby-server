package io.wid.dearby.application.collection

import io.wid.dearby.application.collection.required.CollectionLearningRepository
import io.wid.dearby.application.collection.required.CollectionRepository
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.collection.CollectedField
import io.wid.dearby.domain.collection.CollectionHint
import io.wid.dearby.domain.collection.CollectionInstruction
import io.wid.dearby.domain.collection.CollectionItem
import io.wid.dearby.domain.collection.CollectionLabel
import io.wid.dearby.domain.collection.CollectionLearning
import io.wid.dearby.domain.collection.FieldMethods
import io.wid.dearby.domain.collection.InstructionScope
import io.wid.dearby.domain.collection.LearnedField
import io.wid.dearby.domain.collection.LearningStatus
import io.wid.dearby.domain.collection.LearningTrigger
import io.wid.dearby.domain.program.ProgramId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

// 확인하며 되풀이하기의 "방법 알아내기"와 운영자 힌트(docs/api/collection.md "확인하며 되풀이하기", "힌트").
// 운영자가 결과에 정답을 남기면(또는 힌트를 적으면) 방법 알아내기를 요청해 두고, 배치가 가져가(claim) 그 실행에서 받은 페이지를 다시 받아
// Claude에게 정답이 어디에 어떻게 적혀 있었는지 추론하게 한다. 찾은 칸의 방법은 시리즈 지침의 "칸별 찾는 방법" 절에 칸 단위로 넣어 새 판으로 바로 적용한다.
// 힌트는 시리즈 · 칸마다 하나이고, 같은 칸이 서로 다른 결과에서 두 번 이상 고쳐지면 "힌트가 필요한 칸"으로 알린다
@Service
class CollectionLearningService(
    private val repository: CollectionRepository,
    private val learningStore: CollectionLearningRepository,
    private val instructionService: CollectionInstructionService,
    private val programService: ProgramService,
) {

    // 배치가 방법 알아내기에 쓰는 것
    data class Task(
        val learning: CollectionLearning,
        val item: CollectionItem,
        val label: CollectionLabel,
        val programName: String,
        val websiteUrl: String?,
        // 다시 받을 페이지: 결과의 출처, 그 실행에서 받은 페이지(받은 차례대로)
        val pageUrls: List<String>,
        val hints: Map<CollectedField, String>,
        val instruction: CollectionInstruction?,
    )

    // 칸 하나의 힌트 상태. wrongCount는 countedFrom 뒤 그 칸에 정답이 남은 결과 수
    data class HintStatus(
        val field: CollectedField,
        val hint: CollectionHint?,
        val wrongCount: Int,
        val lastWrongAt: OffsetDateTime?,
        val needsHint: Boolean,
        // NO_HINT: 힌트가 없음, HINT_NOT_WORKING: 힌트를 적은 뒤에도 두 번 이상 틀림. needsHint가 아니면 null
        val reason: String?,
    )

    // 결과에 정답을 남겼을 때(CollectionReviewService.label). 같은 결과에 아직 가져가지 않은 요청이 있으면 칸을 합친다
    @Transactional
    fun requestFromLabel(item: CollectionItem, fields: List<CollectedField>, by: UserId?): CollectionLearning? {
        if (fields.isEmpty()) return null
        return enqueue(item, fields, LearningTrigger.LABEL, by)
    }

    /**
     * @throws NotFoundException 없는 프로그램일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun learnings(programId: ProgramId): List<CollectionLearning> {
        programService.get(programId, CollectionActors.COLLECTOR)
        return learningStore.findLearnings(programId, HISTORY)
    }

    /**
     * @throws NotFoundException 없는 방법 알아내기일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun learning(id: UUID): CollectionLearning = learningStore.findLearning(id) ?: throw learningNotFound(id)

    // 배치: 기다리는 방법 알아내기 하나를 가져간다. 없으면 null. 오래 RUNNING인 것은 먼저 FAILED로 닫는다.
    // 그새 라벨이 지워졌거나 고친 칸이 없어졌으면 FAILED로 닫고 다음 것을 본다
    @Transactional
    fun claim(): Task? {
        val now = CollectionActors.now()
        learningStore.failStaleLearnings(now.minus(STALE_LEARNING), now)
        var task: Task? = null
        var tries = 0
        while (task == null && tries++ < MAX_SKIPS) {
            val learning = learningStore.claimLearning(now) ?: break
            task = taskOf(learning, now)
        }
        return task
    }

    // 가져간 방법 알아내기의 데이터. 라벨이 지워졌거나 고친 칸이 없어졌으면 FAILED로 닫고 null
    private fun taskOf(learning: CollectionLearning, now: OffsetDateTime): Task? {
        val item = repository.findItem(learning.itemId)
        val label = repository.findLabel(learning.itemId)
        val fields = learning.fields.filter { label != null && it in label.correctedFields }
        if (item == null || label == null || fields.isEmpty()) {
            learningStore.updateLearning(
                learning.copy(status = LearningStatus.FAILED, error = "정답 라벨이 지워졌거나 고친 칸이 없어짐", finishedAt = now),
            )
            return null
        }
        val instruction = repository.findActiveInstruction(InstructionScope.PROGRAM, learning.programId)
        val claimed = learning.copy(fields = fields, baseInstructionId = instruction?.id)
        learningStore.updateLearning(claimed)
        val program = programService.get(learning.programId, CollectionActors.COLLECTOR).program
        return Task(
            learning = claimed,
            item = item,
            label = label,
            programName = program.name,
            websiteUrl = program.websiteUrl,
            pageUrls = pageUrls(item),
            hints = learningStore.findHints(learning.programId)
                .mapNotNull { hint -> hint.body?.let { hint.field to it } }
                .toMap(),
            instruction = instruction,
        )
    }

    /**
     * 배치: 방법 알아내기 결과. 찾은 칸(found, 방법 글이 있음)이 있으면 시리즈 지침의 "칸별 찾는 방법" 절에 그 칸만 넣은 새 판(LEARNED)을 만들어
     * 바로 적용하고 APPLIED, 하나도 없으면 NOT_FOUND, error가 있고 결과가 없으면 FAILED.
     * @throws NotFoundException 없는 방법 알아내기일 때
     * @throws ConflictException 도는 중이 아닐 때(LEARNING_NOT_RUNNING)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun finish(
        id: UUID,
        results: List<LearnedField>,
        model: String?,
        stats: Map<String, Any?>?,
        error: String?,
    ): CollectionLearning {
        val learning = learningStore.findLearning(id) ?: throw learningNotFound(id)
        if (learning.status != LearningStatus.RUNNING) {
            throw ConflictException("도는 중인 방법 알아내기가 아닙니다", "Learning not running: $id", "LEARNING_NOT_RUNNING")
        }
        val now = CollectionActors.now()
        val base = learning.copy(
            model = model?.take(MODEL_MAX_LENGTH),
            stats = stats,
            error = error?.take(TEXT_MAX_LENGTH),
            finishedAt = now,
        )
        val finished = if (error != null && results.isEmpty()) {
            base.copy(status = LearningStatus.FAILED)
        } else {
            withResults(learning, base, results)
        }
        learningStore.updateLearning(finished)
        return finished
    }

    // 칸마다 결과를 맞추고(요청한 칸만, 빠진 칸은 찾지 못함), 찾은 칸의 방법을 시리즈 지침 새 판으로 적용한다
    private fun withResults(
        learning: CollectionLearning,
        base: CollectionLearning,
        results: List<LearnedField>,
    ): CollectionLearning {
        val checked = learning.fields.map { field ->
            val result = results.firstOrNull { it.field == field.key }
            when {
                result == null -> LearnedField(field.key, false, reason = "결과에 이 칸이 없음")

                result.found && result.method.isNullOrBlank() -> trimmed(
                    result,
                ).copy(found = false, reason = "방법 글이 비어 있음")

                else -> trimmed(result)
            }
        }
        val methods = checked.filter { it.found }.map {
            FieldMethods.Method(CollectedField.ofKey(it.field)!!, it.method!!, it.pageUrl, it.quote)
        }
        val note = "방법 알아내기: ${methods.joinToString(", ") { it.field.key }} (결과 ${learning.itemId})"
        val instruction = methods.takeIf { it.isNotEmpty() }
            ?.let { instructionService.applyLearned(learning.programId, it, note) }
        return when {
            methods.isEmpty() -> base.copy(status = LearningStatus.NOT_FOUND, results = checked)

            instruction == null -> base.copy(
                status = LearningStatus.FAILED,
                results = checked,
                error = "새 판이 지침 길이 한도를 넘어 만들지 못함",
            )

            else -> base.copy(status = LearningStatus.APPLIED, results = checked, instructionId = instruction.id)
        }
    }

    /**
     * 시리즈의 모든 칸의 힌트 상태(칸 차례대로).
     * @throws NotFoundException 없는 프로그램일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun hints(programId: ProgramId): List<HintStatus> {
        programService.get(programId, CollectionActors.COLLECTOR)
        return statuses(programId)
    }

    // 힌트가 필요한 칸만(흐름 상태에 싣는다)
    @Transactional(readOnly = true)
    fun hintsNeeded(programId: ProgramId): List<HintStatus> = statuses(programId).filter { it.needsHint }

    /**
     * 힌트를 적거나 고친다. 틀린 횟수는 이때부터 다시 센다. 그 칸에 정답을 남긴 가장 최근 결과로 방법 알아내기를 요청한다(힌트를 스킬에 반영).
     * @throws NotFoundException 없는 프로그램일 때
     * @throws InvalidInputException 칸 이름이 틀리거나 글이 비었거나 500자를 넘을 때
     */
    @Throws(NotFoundException::class, InvalidInputException::class)
    @Transactional
    fun saveHint(programId: ProgramId, fieldKey: String, body: String, by: UserId): HintStatus {
        programService.get(programId, CollectionActors.COLLECTOR)
        val field = fieldOf(fieldKey)
        val text = body.replace("\r\n", "\n").trim()
        if (text.isEmpty() || text.length > CollectionHint.BODY_MAX_LENGTH) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: body")
        }
        val now = CollectionActors.now()
        learningStore.saveHint(CollectionHint(programId, field, text, now, null, by, now))
        val latest = repository.findCorrectedLabels(programId, MAX_LABELS).firstOrNull { field in it.correctedFields }
        latest?.let { repository.findItem(it.itemId) }?.let { enqueue(it, listOf(field), LearningTrigger.HINT, by) }
        return statuses(programId).first { it.field == field }
    }

    /**
     * 힌트를 지운다(틀린 횟수는 다시 세지 않는다).
     * @throws NotFoundException 없는 프로그램이거나 힌트가 없을 때(HINT_NOT_FOUND)
     * @throws InvalidInputException 칸 이름이 틀릴 때
     */
    @Throws(NotFoundException::class, InvalidInputException::class)
    @Transactional
    fun deleteHint(programId: ProgramId, fieldKey: String, by: UserId) {
        programService.get(programId, CollectionActors.COLLECTOR)
        val field = fieldOf(fieldKey)
        val hint = learningStore.findHints(programId).firstOrNull { it.field == field && it.body != null }
            ?: throw NotFoundException("힌트를 찾을 수 없습니다", "Hint not found: $programId $fieldKey", "HINT_NOT_FOUND")
        learningStore.saveHint(hint.copy(body = null, updatedBy = by, updatedAt = CollectionActors.now()))
    }

    /**
     * "힌트가 필요한 칸" 안내를 이번만 건너뛴다. 이 뒤에 그 칸이 또 고쳐지면 다시 안내한다.
     * @throws NotFoundException 없는 프로그램일 때
     * @throws InvalidInputException 칸 이름이 틀릴 때
     */
    @Throws(NotFoundException::class, InvalidInputException::class)
    @Transactional
    fun dismissHint(programId: ProgramId, fieldKey: String, by: UserId): HintStatus {
        programService.get(programId, CollectionActors.COLLECTOR)
        val field = fieldOf(fieldKey)
        val now = CollectionActors.now()
        val hint = learningStore.findHints(programId).firstOrNull { it.field == field }
        learningStore.saveHint(
            hint?.copy(dismissedAt = now, updatedBy = by, updatedAt = now)
                ?: CollectionHint(programId, field, null, null, now, by, now),
        )
        return statuses(programId).first { it.field == field }
    }

    private fun enqueue(
        item: CollectionItem,
        fields: List<CollectedField>,
        trigger: LearningTrigger,
        by: UserId?,
    ): CollectionLearning {
        val now = CollectionActors.now()
        val open = learningStore.findRequestedLearning(item.id)
        if (open != null) {
            val merged = (open.fields + fields).distinct().sortedBy { it.ordinal }
            val trig = if (trigger == LearningTrigger.HINT) trigger else open.trigger
            return open.copy(fields = merged, trigger = trig, requestedBy = by ?: open.requestedBy)
                .also(learningStore::updateLearning)
        }
        val learning = CollectionLearning(
            id = UUID.randomUUID(),
            programId = item.programId,
            itemId = item.id,
            runId = item.runId,
            trigger = trigger,
            status = LearningStatus.REQUESTED,
            fields = fields.distinct().sortedBy { it.ordinal },
            results = null,
            baseInstructionId = null,
            instructionId = null,
            model = null,
            stats = null,
            error = null,
            requestedBy = by,
            requestedAt = now,
            startedAt = null,
            finishedAt = null,
        )
        learningStore.createLearning(learning)
        return learning
    }

    private fun statuses(programId: ProgramId): List<HintStatus> {
        val hints = learningStore.findHints(programId).associateBy { it.field }
        val labels = repository.findCorrectedLabels(programId, MAX_LABELS)
        return CollectedField.entries.map { field ->
            val hint = hints[field]
            val wrong = labels.filter { label ->
                // 뜻이 같게 고친 것(공백 · 구두점 · 순서 · 일정 제목만 다름)은 틀린 것으로 세지 않는다
                field in label.correctedFields && !label.original.sameMeaning(field, label.correct) &&
                    hint?.countedFrom?.let { label.updatedAt.isAfter(it) } != false
            }
            val lastWrongAt = wrong.maxOfOrNull { it.updatedAt }
            val dismissed = hint?.dismissedAt
            val needs = wrong.size >= CollectionHint.WRONG_THRESHOLD &&
                (dismissed == null || lastWrongAt!!.isAfter(dismissed))
            HintStatus(
                field = field,
                hint = hint,
                wrongCount = wrong.size,
                lastWrongAt = lastWrongAt,
                needsHint = needs,
                reason = when {
                    !needs -> null
                    hint?.body != null -> "HINT_NOT_WORKING"
                    else -> "NO_HINT"
                },
            )
        }
    }

    // 다시 받을 페이지: 결과의 출처, 그 실행에서 받은 페이지(실행 stats의 fetch_page 기록 가운데 받은 것)
    private fun pageUrls(item: CollectionItem): List<String> {
        val calls = repository.findRun(item.runId)?.stats?.get("calls") as? List<*>
        val fetched = calls.orEmpty().mapNotNull { call ->
            val map = call as? Map<*, *> ?: return@mapNotNull null
            val result = map["result"] as? String
            if (map["name"] == "fetch_page" && result?.startsWith("받음") == true) map["url"] as? String else null
        }
        return (listOf(item.sourceUrl) + fetched).map { it.trim() }.filter { it.startsWith("https://") }
            .distinct().take(MAX_PAGES)
    }

    private fun trimmed(result: LearnedField) = result.copy(
        method = result.method?.trim()?.take(FieldMethods.METHOD_MAX_LENGTH)?.ifEmpty { null },
        quote = result.quote?.trim()?.take(QUOTE_MAX_LENGTH)?.ifEmpty { null },
        pageUrl = result.pageUrl?.trim()?.take(URL_MAX_LENGTH)?.ifEmpty { null },
        whyWrong = result.whyWrong?.trim()?.take(TEXT_MAX_LENGTH)?.ifEmpty { null },
        reason = result.reason?.trim()?.take(TEXT_MAX_LENGTH)?.ifEmpty { null },
    )

    private fun fieldOf(key: String) =
        CollectedField.ofKey(key) ?: throw InvalidInputException("요청 값이 올바르지 않습니다: field")

    private fun learningNotFound(id: UUID) =
        NotFoundException("방법 알아내기를 찾을 수 없습니다", "Learning not found: $id", "LEARNING_NOT_FOUND")

    private companion object {
        val STALE_LEARNING: Duration = Duration.ofMinutes(30)
        const val HISTORY = 30
        const val MAX_SKIPS = 5
        const val MAX_LABELS = 500
        const val MAX_PAGES = 15
        const val MODEL_MAX_LENGTH = 100
        const val TEXT_MAX_LENGTH = 1000
        const val QUOTE_MAX_LENGTH = 500
        const val URL_MAX_LENGTH = 500
    }
}
