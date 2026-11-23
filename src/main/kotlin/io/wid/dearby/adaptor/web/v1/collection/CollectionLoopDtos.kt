package io.wid.dearby.adaptor.web.v1.collection

import io.wid.dearby.application.collection.CollectionLearningService
import io.wid.dearby.application.collection.CollectionLoopService
import io.wid.dearby.application.collection.CollectionReviewService
import io.wid.dearby.application.collection.CollectionService
import io.wid.dearby.domain.collection.CollectionLearning
import io.wid.dearby.domain.collection.FieldMethods
import io.wid.dearby.domain.collection.LearnedField
import io.wid.dearby.domain.collection.LearningStatus
import io.wid.dearby.domain.collection.LearningTrigger
import java.time.OffsetDateTime
import java.util.UUID

// 확인하며 되풀이하기 · 힌트의 응답 모양(docs/api/collection.md "확인하며 되풀이하기", "힌트", "흐름 상태")

// 다시 수집한 결과를 앞 결과와 견준 것
data class ComparisonResponse(
    val previousItemId: UUID?,
    val previousRunId: UUID?,
    val changedFields: List<String>,
    val correctionLabelItemId: UUID?,
    val corrections: List<CorrectionCheckResponse>,
) {
    companion object {
        fun from(comparison: CollectionReviewService.Comparison) = ComparisonResponse(
            comparison.previousItemId,
            comparison.previousRunId,
            comparison.changedFields.map { it.key },
            comparison.correctionLabelItemId,
            comparison.corrections.map {
                CorrectionCheckResponse(it.field.key, it.fixed, it.autoCorrected, it.collected, it.correct)
            },
        )
    }
}

data class CorrectionCheckResponse(
    val field: String,
    val fixed: Boolean,
    val autoCorrected: Boolean,
    val collected: Any?,
    val correct: Any?,
)

data class LearningResponse(
    val id: UUID,
    val programId: UUID,
    val itemId: UUID,
    val runId: UUID?,
    val trigger: LearningTrigger,
    val status: LearningStatus,
    val fields: List<String>,
    val results: List<LearnedField>?,
    val baseInstructionId: UUID?,
    val instructionId: UUID?,
    val model: String?,
    val stats: Map<String, Any?>?,
    val error: String?,
    val requestedBy: UUID?,
    val requestedByUser: PersonResponse?,
    val requestedAt: OffsetDateTime,
    val startedAt: OffsetDateTime?,
    val finishedAt: OffsetDateTime?,
) {
    companion object {
        fun from(learning: CollectionLearning, people: People) = with(learning) {
            LearningResponse(
                id, programId, itemId, runId, trigger, status, fields.map { it.key }, results, baseInstructionId,
                instructionId, model, stats, error, requestedBy, people.of(requestedBy), requestedAt, startedAt,
                finishedAt,
            )
        }
    }
}

data class HintResponse(
    val body: String,
    val updatedAt: OffsetDateTime,
    val updatedBy: UUID?,
    val updatedByUser: PersonResponse?,
)

// 칸 하나의 힌트 상태. hint는 글이 있을 때만
data class HintStatusResponse(
    val field: String,
    val fieldLabel: String,
    val hint: HintResponse?,
    val countedFrom: OffsetDateTime?,
    val dismissedAt: OffsetDateTime?,
    val wrongCount: Int,
    val lastWrongAt: OffsetDateTime?,
    val needsHint: Boolean,
    val reason: String?,
) {
    companion object {
        fun from(status: CollectionLearningService.HintStatus, people: People) = HintStatusResponse(
            field = status.field.key,
            fieldLabel = FieldMethods.LABELS[status.field].orEmpty(),
            hint = status.hint?.takeIf { it.body != null }?.let {
                HintResponse(it.body!!, it.updatedAt, it.updatedBy, people.of(it.updatedBy))
            },
            countedFrom = status.hint?.countedFrom,
            dismissedAt = status.hint?.dismissedAt,
            wrongCount = status.wrongCount,
            lastWrongAt = status.lastWrongAt,
            needsHint = status.needsHint,
            reason = status.reason,
        )
    }
}

data class HintRequest(val body: String)

data class LoopResponse(
    val programId: UUID,
    val programName: String,
    val state: CollectionLoopService.LoopState,
    val requestedAt: OffsetDateTime?,
    val manualRunsToday: Int,
    val manualRunsLimit: Int,
    val latestRun: RunResponse?,
    val items: List<ItemResponse>,
    val unreviewedCount: Int,
    val latestLearning: LearningResponse?,
    val programInstruction: InstructionResponse?,
    val hintsNeeded: List<HintStatusResponse>,
) {
    companion object {
        fun from(loop: CollectionLoopService.Loop, people: People) = LoopResponse(
            programId = loop.programId,
            programName = loop.programName,
            state = loop.state,
            requestedAt = loop.settings.requestedAt,
            manualRunsToday = loop.manualRunsToday,
            manualRunsLimit = CollectionService.MANUAL_RUNS_PER_DAY,
            latestRun = loop.latestRun?.let(RunResponse::from),
            items = loop.items.map { ItemResponse.from(it, people) },
            unreviewedCount = loop.unreviewedCount,
            latestLearning = loop.latestLearning?.let { LearningResponse.from(it, people) },
            programInstruction = loop.programInstruction?.let { InstructionResponse.from(it, people) },
            hintsNeeded = loop.hintsNeeded.map { HintStatusResponse.from(it, people) },
        )
    }
}
