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

// LEARNED: 방법 알아내기가 만들어 바로 적용한 시리즈 지침(V93)
enum class InstructionSource { SEED, OPERATOR, OPTIMIZER, LEARNED }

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

// 방법 알아내기(docs/api/collection.md "확인하며 되풀이하기"). LABEL: 운영자가 정답을 남김, HINT: 운영자가 힌트를 적거나 고침
enum class LearningTrigger { LABEL, HINT }

// REQUESTED: 배치가 가져가길 기다림, RUNNING: 배치가 도는 중, APPLIED: 한 칸 이상 방법을 알아내 시리즈 지침 새 판을 적용함,
// NOT_FOUND: 어느 칸도 정답을 원문에서 찾지 못함(지어내지 않음), FAILED: 페이지 받기 · Claude 실행이 실패함
enum class LearningStatus {
    REQUESTED,
    RUNNING,
    APPLIED,
    NOT_FOUND,
    FAILED,
    ;

    val open: Boolean get() = this == REQUESTED || this == RUNNING
}

// 칸 하나의 방법 알아내기 결과. found면 method(다음 수집이 읽을 찾는 법) · quote(정답이 적힌 원문 구절) · pageUrl,
// 아니면 reason(찾지 못한 까닭). whyWrong은 지난 수집이 왜 틀렸는지(찾았을 때)
data class LearnedField(
    val field: String,
    val found: Boolean,
    val method: String? = null,
    val quote: String? = null,
    val pageUrl: String? = null,
    val whyWrong: String? = null,
    val reason: String? = null,
)

data class CollectionLearning(
    val id: UUID,
    val programId: ProgramId,
    val itemId: UUID,
    val runId: UUID?,
    val trigger: LearningTrigger,
    val status: LearningStatus,
    val fields: List<CollectedField>,
    val results: List<LearnedField>?,
    val baseInstructionId: UUID?,
    val instructionId: UUID?,
    val model: String?,
    val stats: Map<String, Any?>?,
    val error: String?,
    val requestedBy: UserId?,
    val requestedAt: OffsetDateTime,
    val startedAt: OffsetDateTime?,
    val finishedAt: OffsetDateTime?,
)

// 운영자 힌트(시리즈 · 칸마다 하나). body가 null이면 힌트가 없다(지웠거나 안내를 건너뛰기만 함).
// countedFrom 뒤의 정답 라벨부터 틀린 횟수를 센다(null이면 처음부터). dismissedAt은 "힌트가 필요한 칸" 안내를 건너뛴 시각
data class CollectionHint(
    val programId: ProgramId,
    val field: CollectedField,
    val body: String?,
    val countedFrom: OffsetDateTime?,
    val dismissedAt: OffsetDateTime?,
    val updatedBy: UserId?,
    val updatedAt: OffsetDateTime,
) {
    companion object {
        const val BODY_MAX_LENGTH = 500

        // 같은 칸이 이만큼(서로 다른 수집 결과에서) 틀리면 힌트를 적으라고 안내한다(계약: 두 번 이상)
        const val WRONG_THRESHOLD = 2
    }
}
