package io.wid.dearby.application.collection.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.collection.CollectionInstruction
import io.wid.dearby.domain.collection.CollectionItem
import io.wid.dearby.domain.collection.CollectionLabel
import io.wid.dearby.domain.collection.CollectionOptimization
import io.wid.dearby.domain.collection.CollectionRun
import io.wid.dearby.domain.collection.CollectionSettings
import io.wid.dearby.domain.collection.InstructionActivation
import io.wid.dearby.domain.collection.InstructionScope
import io.wid.dearby.domain.collection.InstructionStatus
import io.wid.dearby.domain.collection.ItemStatus
import io.wid.dearby.domain.collection.RunTrigger
import io.wid.dearby.domain.program.ProgramId
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

// 수집 설정 · 실행 · 결과 · 라벨 · 지침 · 최적화의 저장소(V84). 한 기능의 표들이라 하나로 둔다
@Suppress("TooManyFunctions") // 표마다 읽기 · 쓰기 몇 개씩이다
interface CollectionRepository {

    fun findSettings(programId: ProgramId): CollectionSettings?

    fun saveSettings(settings: CollectionSettings, updatedBy: UserId?)

    fun findAllSettings(): List<CollectionSettings>

    fun setRequested(programId: ProgramId, at: OffsetDateTime?)

    // 돌 시리즈와 그 까닭. MANUAL: 운영자가 수집을 요청했고 도는 실행 · 기다리거나 도는 방법 알아내기가 없는 것.
    // SCHEDULE: 켰고 오늘 실행이 아예 없으며 주기가 지난 것. manualOnly면 MANUAL만(배치의 짧은 확인)
    fun findDue(today: LocalDate, manualOnly: Boolean): List<Pair<ProgramId, RunTrigger>>

    // 시리즈에 도는(RUNNING) 실행이 있는지
    fun hasRunningRun(programId: ProgramId): Boolean

    // 그날 실패하지 않은 운영자 요청 실행(MANUAL) 수
    fun countManualRuns(programId: ProgramId, date: LocalDate): Int

    // 오래 RUNNING인 실행(배치가 죽음)을 FAILED로 닫는다
    fun failStaleRuns(startedBefore: OffsetDateTime, now: OffsetDateTime): Int

    // 같은 시리즈 · 날짜에 실패하지 않은 실행이 있으면 false
    fun createRun(run: CollectionRun): Boolean

    fun findRun(id: UUID): CollectionRun?

    fun updateRun(run: CollectionRun)

    fun findRuns(programId: ProgramId?, offset: Long, limit: Int): List<CollectionRun>

    fun countRuns(programId: ProgramId?): Int

    fun findLatestRuns(programIds: Collection<ProgramId>): Map<ProgramId, CollectionRun>

    fun createItem(item: CollectionItem)

    fun updateItem(item: CollectionItem)

    fun findItem(id: UUID): CollectionItem?

    fun findItemForUpdate(id: UUID): CollectionItem?

    fun findItemsByRun(runId: UUID): List<CollectionItem>

    fun findItems(programId: ProgramId?, status: ItemStatus?, offset: Long, limit: Int): List<CollectionItem>

    fun countItems(programId: ProgramId?, status: ItemStatus?): Int

    fun countItemsByRun(runIds: Collection<UUID>): Map<UUID, Map<ItemStatus, Int>>

    fun countPendingByProgram(programIds: Collection<ProgramId>): Map<ProgramId, Int>

    // 같은 기수(이름 키나 기수 키가 같은)의 확인 대기 결과
    fun findPendingByKeys(programId: ProgramId, nameKey: String, roundKey: String?): List<CollectionItem>

    // 같은 기수의 결과가 반영된(이어진) 활동. 가장 최근 것
    fun findLinkedActivity(programId: ProgramId, nameKey: String, roundKey: String?): ActivityId?

    // 같은 기수(이름 키나 기수 키가 같은)의 결과 가운데 before보다 먼저 만든, 다른 실행의 가장 최근 결과(다시 수집한 결과와 견줄 앞 결과)
    fun findPreviousItem(
        programId: ProgramId,
        nameKey: String,
        roundKey: String?,
        before: OffsetDateTime,
        runId: UUID,
    ): CollectionItem?

    // 같은 기수의 결과 가운데 before보다 먼저 만든 결과에 단 가장 최근의 고친 라벨(CORRECTED)
    fun findPreviousCorrection(
        programId: ProgramId,
        nameKey: String,
        roundKey: String?,
        before: OffsetDateTime,
    ): CollectionLabel?

    // 시리즈의 고친 라벨(CORRECTED), 최근 것부터(힌트가 필요한 칸 세기 · 힌트로 방법 알아내기)
    fun findCorrectedLabels(programId: ProgramId, limit: Int): List<CollectionLabel>

    fun findLabel(itemId: UUID): CollectionLabel?

    fun findLabels(itemIds: Collection<UUID>): Map<UUID, CollectionLabel>

    fun saveLabel(label: CollectionLabel)

    fun deleteLabel(itemId: UUID): Boolean

    fun findRecentLabels(programId: ProgramId, limit: Int): List<CollectionLabel>

    // 같은 기수의 결과에 단 라벨(같은 실수 보정에 쓴다)
    fun findLabelsByKeys(programId: ProgramId, nameKey: String, roundKey: String?): List<CollectionLabel>

    // 정답이 있는 라벨(CORRECT · CORRECTED). programId가 없으면 모든 시리즈
    fun findAnswerLabels(programId: ProgramId?, limit: Int): List<CollectionLabel>

    fun countAnswerLabels(programId: ProgramId?): Int

    // 범위 하나의 지침 쓰기를 차례로 세운다(트랜잭션 잠금)
    fun lockInstructions(scope: InstructionScope, programId: ProgramId?)

    fun findActiveInstruction(scope: InstructionScope, programId: ProgramId?): CollectionInstruction?

    fun findActiveProgramInstructions(programIds: Collection<ProgramId>): Map<ProgramId, CollectionInstruction>

    fun findInstruction(id: UUID): CollectionInstruction?

    fun findInstructions(scope: InstructionScope, programId: ProgramId?): List<CollectionInstruction>

    fun nextInstructionVersion(scope: InstructionScope, programId: ProgramId?): Int

    fun createInstruction(instruction: CollectionInstruction)

    fun updateInstructionStatus(id: UUID, status: InstructionStatus, activatedAt: OffsetDateTime?)

    fun createActivation(activation: InstructionActivation, scope: InstructionScope, programId: ProgramId?)

    fun findActivations(scope: InstructionScope, programId: ProgramId?, limit: Int): List<InstructionActivation>

    fun createOptimization(optimization: CollectionOptimization)

    fun findOptimization(id: UUID): CollectionOptimization?

    fun findOptimizations(programId: ProgramId?, common: Boolean, limit: Int): List<CollectionOptimization>

    fun hasOpenOptimization(programId: ProgramId?): Boolean

    // 가장 먼저 요청된 REQUESTED 하나를 RUNNING으로 바꿔 가져간다(여럿이 불러도 하나만 가져간다)
    fun claimOptimization(now: OffsetDateTime): CollectionOptimization?

    fun updateOptimization(optimization: CollectionOptimization)

    fun failStaleOptimizations(startedBefore: OffsetDateTime, now: OffsetDateTime): Int

    // 가져온 실행(V95) 가운데 아직 반영하지 않은 것(applied_at이 null), 등록한 차례로
    fun findUnappliedImportRuns(): List<UUID>

    fun markImportRunApplied(runId: UUID, at: OffsetDateTime)
}
