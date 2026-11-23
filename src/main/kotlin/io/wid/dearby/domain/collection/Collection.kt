package io.wid.dearby.domain.collection

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.program.ProgramId
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

// 자동 수집의 기록들(docs/api/collection.md). 저장 모양은 V84

// 시리즈마다의 수집 설정. 행이 없으면 DEFAULT(꺼짐)와 같다
data class CollectionSettings(
    val programId: ProgramId,
    val enabled: Boolean,
    val intervalDays: Int,
    val sourceUrls: List<String>,
    val autoPublish: Boolean,
    val requestedAt: OffsetDateTime?,
    val updatedAt: OffsetDateTime?,
) {
    companion object {
        const val MIN_INTERVAL_DAYS = 1
        const val MAX_INTERVAL_DAYS = 90
        const val DEFAULT_INTERVAL_DAYS = 7
        const val MAX_SOURCE_URLS = 10

        fun default(programId: ProgramId) =
            CollectionSettings(programId, false, DEFAULT_INTERVAL_DAYS, emptyList(), false, null, null)
    }
}

enum class RunTrigger { SCHEDULE, MANUAL }

enum class RunStatus { RUNNING, SUCCEEDED, FAILED }

data class CollectionRun(
    val id: UUID,
    val programId: ProgramId,
    val runDate: LocalDate,
    val trigger: RunTrigger,
    val status: RunStatus,
    val startedAt: OffsetDateTime,
    val finishedAt: OffsetDateTime?,
    val foundCount: Int,
    val rejectedCount: Int,
    val error: String?,
    val model: String?,
    val commonInstructionId: UUID?,
    val programInstructionId: UUID?,
    val stats: Map<String, Any?>?,
)

// NEW: 새 기수(반영하면 활동을 만든다), UPDATE: 이미 있는 활동의 새 값
enum class ItemKind { NEW, UPDATE }

// PENDING: 운영자 확인 대기, APPLIED: 활동에 반영함, UNCHANGED: 활동과 같아 할 일 없음, DISMISSED: 운영자가 버림,
// SUPERSEDED: 같은 기수의 더 새 결과가 와서 물러남
enum class ItemStatus { PENDING, APPLIED, UNCHANGED, DISMISSED, SUPERSEDED }

data class CollectionItem(
    val id: UUID,
    val runId: UUID,
    val programId: ProgramId,
    val activityId: ActivityId?,
    val kind: ItemKind,
    val status: ItemStatus,
    val roundKey: String?,
    val nameKey: String,
    val name: String,
    val sourceUrl: String,
    val evidenceQuote: String?,
    val collected: CollectedActivity,
    val effective: CollectedActivity,
    val autoCorrectedFields: List<CollectedField>,
    val error: String?,
    val collectedAt: OffsetDateTime,
    val createdAt: OffsetDateTime,
    val decidedAt: OffsetDateTime?,
    val decidedBy: UserId?,
    // 근거 구절이 그 실행에서 받은 페이지 글에 있었는지(배치가 대조, docs/api/collection.md "근거 구절 대조"). null은 대조하지 않은 결과
    val evidenceVerified: Boolean? = null,
)

// CORRECT: 이 결과는 맞음, CORRECTED: 고친 칸이 있음, COMMENT: 글 피드백만
enum class LabelVerdict { CORRECT, CORRECTED, COMMENT }

data class CollectionLabel(
    val itemId: UUID,
    val programId: ProgramId,
    val sourceUrl: String,
    val verdict: LabelVerdict,
    val original: CollectedActivity,
    val correct: CollectedActivity,
    val correctedFields: List<CollectedField>,
    val comment: String?,
    val labelledBy: UserId?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
) {
    // 칸별로 견준 수(원본이나 정답에 값이 있는 칸)와 맞은 수. 일치율 추이에 쓴다
    fun fieldScore(): Pair<Int, Int> {
        val compared = CollectedField.entries.filter { original.present(it) || correct.present(it) }
        return compared.size to compared.count { it !in correctedFields }
    }

    companion object {
        const val COMMENT_MAX_LENGTH = 2000
    }
}

enum class InstructionScope { COMMON, PROGRAM }

enum class InstructionStatus { CANDIDATE, ACTIVE, RETIRED, DISCARDED }

enum class InstructionSource { SEED, OPERATOR, OPTIMIZER }

data class CollectionInstruction(
    val id: UUID,
    val scope: InstructionScope,
    val programId: ProgramId?,
    val version: Int,
    val body: String,
    val status: InstructionStatus,
    val source: InstructionSource,
    val baseId: UUID?,
    val optimizationId: UUID?,
    val note: String?,
    val createdBy: UserId?,
    val createdAt: OffsetDateTime,
    val activatedAt: OffsetDateTime?,
) {
    companion object {
        const val BODY_MAX_LENGTH = 60_000
        const val NOTE_MAX_LENGTH = 500
    }
}

data class InstructionActivation(
    val id: UUID,
    val instructionId: UUID,
    val previousId: UUID?,
    val activatedBy: UserId?,
    val activatedAt: OffsetDateTime,
)

enum class OptimizationStatus { REQUESTED, RUNNING, CANDIDATE, NO_IMPROVEMENT, FAILED }

// 일치율: 전체와 칸별(0~1), 잰 라벨 수
data class FieldAccuracy(val overall: Double, val fields: Map<String, Double>, val count: Int)

// 학습용(train) · 확인용(holdout) 일치율. 확인용이 없으면(라벨이 적음) null
data class AccuracySplit(val train: FieldAccuracy, val holdout: FieldAccuracy?)

data class CollectionOptimization(
    val id: UUID,
    val programId: ProgramId?,
    val status: OptimizationStatus,
    val baseInstructionId: UUID?,
    val candidateInstructionId: UUID?,
    val labelCount: Int,
    val trainCount: Int,
    val holdoutCount: Int,
    val fewLabels: Boolean,
    val baseline: AccuracySplit?,
    val candidate: AccuracySplit?,
    val note: String?,
    val error: String?,
    val requestedBy: UserId?,
    val requestedAt: OffsetDateTime,
    val startedAt: OffsetDateTime?,
    val finishedAt: OffsetDateTime?,
) {
    companion object {
        // 이보다 적으면 확인용을 떼지 않고(모두 학습용) few_labels로 표시한다
        const val MIN_LABELS_FOR_HOLDOUT = 6

        // 새 판이 후보가 되는 조건: 학습용이 나아지고, 확인용이 있으면 확인용도 나아진다
        fun improved(baseline: AccuracySplit, candidate: AccuracySplit): Boolean {
            if (candidate.train.overall <= baseline.train.overall) return false
            val before = baseline.holdout ?: return true
            val after = candidate.holdout ?: return false
            return after.overall > before.overall
        }
    }
}

data class CollectorToken(
    val id: UUID,
    val name: String,
    val tokenHash: String,
    val tokenHint: String,
    val createdBy: UserId?,
    val createdAt: OffsetDateTime,
    val lastUsedAt: OffsetDateTime?,
    val revokedAt: OffsetDateTime?,
)
