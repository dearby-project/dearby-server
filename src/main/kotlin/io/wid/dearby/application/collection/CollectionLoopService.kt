package io.wid.dearby.application.collection

import io.wid.dearby.application.collection.required.CollectionLearningRepository
import io.wid.dearby.application.collection.required.CollectionRepository
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.collection.CollectionInstruction
import io.wid.dearby.domain.collection.CollectionLearning
import io.wid.dearby.domain.collection.CollectionRun
import io.wid.dearby.domain.collection.CollectionSettings
import io.wid.dearby.domain.collection.InstructionScope
import io.wid.dearby.domain.collection.ItemStatus
import io.wid.dearby.domain.collection.LearningStatus
import io.wid.dearby.domain.collection.RunStatus
import io.wid.dearby.domain.program.ProgramId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

// 확인하며 되풀이하기의 흐름 상태(docs/api/collection.md "흐름 상태"). 어드민이 한 시리즈의
// "수집 중 → 확인 대기 → 방법 알아내는 중 → 스킬 새 판 적용됨 → 다시 수집 대기 → 수집 중 …"을 한 번에 그린다
@Service
class CollectionLoopService(
    private val repository: CollectionRepository,
    private val learningStore: CollectionLearningRepository,
    private val programService: ProgramService,
    private val reviewService: CollectionReviewService,
    private val learningService: CollectionLearningService,
) {

    enum class LoopState {
        IDLE, // 실행이 아직 없음
        QUEUED, // 다시 수집을 요청함(배치가 곧 가져감)
        COLLECTING, // 수집 중
        AWAITING_REVIEW, // 마지막 실행의 결과 가운데 확인(라벨)하지 않은 것이 있음
        REVIEWED, // 마지막 실행의 결과를 모두 확인함(또는 결과가 없음)
        LEARNING, // 방법 알아내는 중(기다리거나 도는 중)
        SKILL_APPLIED, // 방법을 알아내 시리즈 지침 새 판을 적용함(다시 수집할 차례)
        NOT_FOUND, // 정답을 원문에서 찾지 못함(까닭은 latestLearning.results)
        LEARNING_FAILED, // 방법 알아내기가 실패함
        RUN_FAILED, // 마지막 실행이 실패함
    }

    data class Loop(
        val programId: ProgramId,
        val programName: String,
        val state: LoopState,
        val settings: CollectionSettings,
        val latestRun: CollectionService.RunSummary?,
        val items: List<CollectionReviewService.ItemView>,
        val unreviewedCount: Int,
        val latestLearning: CollectionLearning?,
        val programInstruction: CollectionInstruction?,
        val hintsNeeded: List<CollectionLearningService.HintStatus>,
        val manualRunsToday: Int,
    )

    /**
     * @throws NotFoundException 없는 프로그램일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun loop(programId: ProgramId): Loop {
        val program = programService.get(programId, CollectionActors.COLLECTOR).program
        val settings = repository.findSettings(programId) ?: CollectionSettings.default(programId)
        val run = repository.findRuns(programId, 0, 1).firstOrNull()
        val items = run?.let { repository.findItemsByRun(it.id) }.orEmpty()
        val views = reviewService.views(items)
        val unreviewed = views.count {
            it.label == null && it.item.status in REVIEWABLE
        }
        val learning = learningStore.findLearnings(programId, 1).firstOrNull()
        val state = stateOf(run, learning, settings, unreviewed)
        val counts = run?.let { repository.countItemsByRun(listOf(it.id))[it.id] }.orEmpty()
        return Loop(
            programId = programId,
            programName = program.name,
            state = state,
            settings = settings,
            latestRun = run?.let { CollectionService.RunSummary(it, program.name, counts) },
            items = views,
            unreviewedCount = unreviewed,
            latestLearning = learning,
            programInstruction = repository.findActiveInstruction(InstructionScope.PROGRAM, programId),
            hintsNeeded = learningService.hintsNeeded(programId),
            manualRunsToday = repository.countManualRuns(programId, CollectionActors.today()),
        )
    }

    private fun stateOf(
        run: CollectionRun?,
        learning: CollectionLearning?,
        settings: CollectionSettings,
        unreviewed: Int,
    ): LoopState {
        // 이 실행이 시작된 뒤에 요청된 방법 알아내기만 이 실행의 다음 단계다
        val afterRun = learning?.takeIf { run == null || it.requestedAt.isAfter(run.startedAt) }
        return when {
            run?.status == RunStatus.RUNNING -> LoopState.COLLECTING
            learning?.status?.open == true -> LoopState.LEARNING
            settings.requestedAt != null -> LoopState.QUEUED
            afterRun != null -> LEARNED[afterRun.status] ?: LoopState.LEARNING_FAILED
            run == null -> LoopState.IDLE
            run.status == RunStatus.FAILED -> LoopState.RUN_FAILED
            unreviewed > 0 -> LoopState.AWAITING_REVIEW
            else -> LoopState.REVIEWED
        }
    }

    private companion object {
        val LEARNED = mapOf(
            LearningStatus.APPLIED to LoopState.SKILL_APPLIED,
            LearningStatus.NOT_FOUND to LoopState.NOT_FOUND,
        )
        val REVIEWABLE = setOf(ItemStatus.PENDING, ItemStatus.APPLIED, ItemStatus.UNCHANGED)
    }
}
