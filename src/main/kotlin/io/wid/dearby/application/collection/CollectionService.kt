package io.wid.dearby.application.collection

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.collection.required.CollectionRepository
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.application.program.ProgramView
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.collection.CollectionInstruction
import io.wid.dearby.domain.collection.CollectionItem
import io.wid.dearby.domain.collection.CollectionLabel
import io.wid.dearby.domain.collection.CollectionRun
import io.wid.dearby.domain.collection.CollectionSettings
import io.wid.dearby.domain.collection.InstructionScope
import io.wid.dearby.domain.collection.ItemStatus
import io.wid.dearby.domain.collection.RunStatus
import io.wid.dearby.domain.collection.RunTrigger
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.util.UUID

// 자동 수집의 설정 · 실행(docs/api/collection.md). 운영자는 시리즈마다 수집을 켜고 주기 · 출처를 정하며 "지금 수집하기"를 누른다.
// 배치는 오늘 돌 시리즈를 받고(due), 시리즈마다 맥락(context: 지침 · 지난 피드백 · 이미 있는 기수)을 받아 실행을 열고 닫는다.
// 결과 올리기는 CollectionUploadService, 확인 · 라벨은 CollectionReviewService다
@Service
class CollectionService(
    private val repository: CollectionRepository,
    private val programService: ProgramService,
    private val activityService: ActivityService,
) {

    data class DueProgram(val programId: ProgramId, val name: String, val trigger: RunTrigger)

    data class Context(
        val program: ProgramView,
        val settings: CollectionSettings,
        val commonInstruction: CollectionInstruction?,
        val programInstruction: CollectionInstruction?,
        val feedback: List<Feedback>,
        val knownActivities: List<Activity>,
    )

    // 지난 수집의 라벨과 그 결과의 기수 이름
    data class Feedback(val label: CollectionLabel, val item: CollectionItem?)

    // 시리즈 목록 화면의 한 줄: 설정, 마지막 실행, 확인 대기 수
    data class Overview(
        val settings: CollectionSettings,
        val program: ProgramView?,
        val lastRun: CollectionRun?,
        val lastRunItemCounts: Map<ItemStatus, Int>,
        val pending: Int,
    )

    /**
     * @throws NotFoundException 없는 프로그램일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun settings(programId: ProgramId): CollectionSettings {
        requireProgram(programId)
        return repository.findSettings(programId) ?: CollectionSettings.default(programId)
    }

    /**
     * 설정을 통째로 바꾼다. 출처는 https 주소 10개까지(같은 주소는 하나로).
     * @throws NotFoundException 없는 프로그램일 때
     * @throws InvalidInputException 주기 · 출처가 규칙에 맞지 않을 때
     */
    @Throws(NotFoundException::class, InvalidInputException::class)
    @Transactional
    fun saveSettings(
        programId: ProgramId,
        enabled: Boolean,
        intervalDays: Int,
        sourceUrls: List<String>,
        autoPublish: Boolean,
        by: UserId,
    ): CollectionSettings {
        requireProgram(programId)
        if (intervalDays !in CollectionSettings.MIN_INTERVAL_DAYS..CollectionSettings.MAX_INTERVAL_DAYS) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: intervalDays")
        }
        val urls = sourceUrls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (urls.size > CollectionSettings.MAX_SOURCE_URLS || urls.any { !isUrl(it) }) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: sourceUrls")
        }
        val current = repository.findSettings(programId)
        val settings = CollectionSettings(
            programId,
            enabled,
            intervalDays,
            urls,
            autoPublish,
            current?.requestedAt,
            CollectionActors.now(),
        )
        repository.saveSettings(settings, by)
        return settings
    }

    /**
     * 지금 수집하기: 배치가 다음 차례(몇 분 안)에 이 시리즈를 돈다. 켜지 않은 시리즈도 한 번 돈다.
     * @throws NotFoundException 없는 프로그램일 때
     * @throws ConflictException 오늘 이미 수집했을 때(ALREADY_COLLECTED_TODAY, 실패한 실행은 세지 않는다)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun requestNow(programId: ProgramId, by: UserId): CollectionSettings {
        requireProgram(programId)
        val last = repository.findRuns(programId, 0, 1).firstOrNull()
        if (last != null && last.runDate == CollectionActors.today() && last.status != RunStatus.FAILED) {
            throw alreadyCollected(programId)
        }
        val current = repository.findSettings(programId)
        if (current == null) repository.saveSettings(CollectionSettings.default(programId), by)
        repository.setRequested(programId, CollectionActors.now())
        return repository.findSettings(programId)!!
    }

    // 설정이 있는 시리즈들(켠 것과 끈 것 모두)과 마지막 실행 · 확인 대기 수
    @Transactional(readOnly = true)
    fun overview(): List<Overview> {
        val settings = repository.findAllSettings()
        val ids = settings.map { it.programId }
        val programs = programService.find(ids, CollectionActors.seoulNow())
        val runs = repository.findLatestRuns(ids)
        val pending = repository.countPendingByProgram(ids)
        val itemCounts = repository.countItemsByRun(runs.values.map { it.id })
        return settings.map {
            val lastRun = runs[it.programId]
            Overview(
                it,
                programs[it.programId],
                lastRun,
                lastRun?.let { run -> itemCounts[run.id] }.orEmpty(),
                pending[it.programId] ?: 0,
            )
        }
            .sortedWith(compareByDescending<Overview> { it.settings.enabled }.thenBy { it.program?.program?.name })
    }

    // 배치: 오늘 돌 시리즈. 오래 RUNNING으로 남은 실행(배치가 죽음)은 먼저 FAILED로 닫아 그날 다시 돌 수 있게 한다
    @Transactional
    fun due(): List<DueProgram> {
        val now = CollectionActors.now()
        repository.failStaleRuns(now.minus(STALE_RUN), now)
        val due = repository.findDue(CollectionActors.today())
        val programs = programService.find(due.map { it.first }, CollectionActors.seoulNow())
        return due.mapNotNull { (id, trigger) -> programs[id]?.let { DueProgram(id, it.program.name, trigger) } }
    }

    /**
     * 배치: 한 시리즈의 수집 맥락. 피드백은 최근 라벨 limit개(1~30).
     * @throws NotFoundException 없는 프로그램일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun context(programId: ProgramId, feedbackLimit: Int): Context {
        val program = requireProgram(programId)
        val labels = repository.findRecentLabels(programId, feedbackLimit.coerceIn(1, MAX_FEEDBACK))
        val items = labels.associate { it.itemId to repository.findItem(it.itemId) }
        return Context(
            program = program,
            settings = repository.findSettings(programId) ?: CollectionSettings.default(programId),
            commonInstruction = repository.findActiveInstruction(InstructionScope.COMMON, null),
            programInstruction = repository.findActiveInstruction(InstructionScope.PROGRAM, programId),
            feedback = labels.map { Feedback(it, items[it.itemId]) },
            knownActivities = activityService.listByProgram(programId, 0, KNOWN_ACTIVITIES, CollectionActors.COLLECTOR)
                .activities.map { it.activity },
        )
    }

    /**
     * 배치: 실행을 연다. "지금 수집하기" 표시는 여기서 지운다.
     * @throws NotFoundException 없는 프로그램일 때
     * @throws ConflictException 오늘 이미 실패하지 않은 실행이 있을 때(ALREADY_COLLECTED_TODAY)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun startRun(
        programId: ProgramId,
        trigger: RunTrigger,
        model: String?,
        commonInstructionId: UUID?,
        programInstructionId: UUID?,
    ): CollectionRun {
        requireProgram(programId)
        val run = CollectionRun(
            id = UUID.randomUUID(),
            programId = programId,
            runDate = CollectionActors.today(),
            trigger = trigger,
            status = RunStatus.RUNNING,
            startedAt = CollectionActors.now(),
            finishedAt = null,
            foundCount = 0,
            rejectedCount = 0,
            error = null,
            model = model?.take(MODEL_MAX_LENGTH),
            // 배치가 알리지 않으면 지금 적용 중인 판을 남긴다
            commonInstructionId = commonInstructionId?.takeIf { repository.findInstruction(it) != null }
                ?: repository.findActiveInstruction(InstructionScope.COMMON, null)?.id,
            programInstructionId = programInstructionId?.takeIf { repository.findInstruction(it) != null }
                ?: repository.findActiveInstruction(InstructionScope.PROGRAM, programId)?.id,
            stats = null,
        )
        if (!repository.createRun(run)) throw alreadyCollected(programId)
        repository.setRequested(programId, null)
        return run
    }

    /**
     * 배치: 실행을 닫는다. 이미 닫힌 실행은 그대로 돌려준다.
     * @throws NotFoundException 없는 실행일 때
     * @throws InvalidInputException status가 RUNNING일 때
     */
    @Throws(NotFoundException::class, InvalidInputException::class)
    @Transactional
    fun finishRun(
        runId: UUID,
        status: RunStatus,
        foundCount: Int,
        rejectedCount: Int,
        error: String?,
        stats: Map<String, Any?>?,
    ): CollectionRun {
        if (status == RunStatus.RUNNING) throw InvalidInputException("요청 값이 올바르지 않습니다: status")
        val run = repository.findRun(runId) ?: throw runNotFound(runId)
        if (run.status != RunStatus.RUNNING) return run
        val finished = run.copy(
            status = status,
            finishedAt = CollectionActors.now(),
            foundCount = foundCount.coerceAtLeast(0),
            rejectedCount = rejectedCount.coerceAtLeast(0),
            error = error?.take(ERROR_MAX_LENGTH),
            stats = stats,
        )
        repository.updateRun(finished)
        return finished
    }

    data class RunPage(val runs: List<RunSummary>, val totalCount: Int)

    data class RunSummary(val run: CollectionRun, val programName: String?, val itemCounts: Map<ItemStatus, Int>)

    /**
     * @throws InvalidInputException page · size가 범위 밖일 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true)
    fun runs(programId: ProgramId?, page: Int, size: Int): RunPage {
        if (page < 0 || size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: page, size")
        val runs = repository.findRuns(programId, page.toLong() * size, size)
        val counts = repository.countItemsByRun(runs.map { it.id })
        val programs = programService.find(runs.map { it.programId }.distinct(), CollectionActors.seoulNow())
        return RunPage(
            runs.map { RunSummary(it, programs[it.programId]?.program?.name, counts[it.id].orEmpty()) },
            repository.countRuns(programId),
        )
    }

    /**
     * @throws NotFoundException 없는 실행일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun run(runId: UUID): RunSummary {
        val run = repository.findRun(runId) ?: throw runNotFound(runId)
        val program = programService.find(listOf(run.programId), CollectionActors.seoulNow())[run.programId]
        return RunSummary(run, program?.program?.name, repository.countItemsByRun(listOf(runId))[runId].orEmpty())
    }

    // 수집 배치 · 운영자 화면이 보는 프로그램(숨긴 프로그램도 본다)
    private fun requireProgram(programId: ProgramId): ProgramView =
        programService.get(programId, CollectionActors.COLLECTOR)

    private fun alreadyCollected(programId: ProgramId) = ConflictException(
        "이 시리즈는 오늘 이미 수집했습니다",
        "Already collected today: $programId",
        "ALREADY_COLLECTED_TODAY",
    )

    private fun runNotFound(runId: UUID) =
        NotFoundException("수집 실행을 찾을 수 없습니다", "Collection run not found: $runId", "RUN_NOT_FOUND")

    private fun isUrl(url: String) = url.length <= URL_MAX_LENGTH && URL.matches(url)

    private companion object {
        val STALE_RUN: Duration = Duration.ofHours(3)
        const val MAX_FEEDBACK = 30
        const val KNOWN_ACTIVITIES = 30
        const val MAX_PAGE_SIZE = 100
        const val URL_MAX_LENGTH = 500
        const val MODEL_MAX_LENGTH = 100
        const val ERROR_MAX_LENGTH = 2000
        val URL = Regex(Activity.URL_PATTERN)
    }
}
