package io.wid.dearby.adaptor.web.v1.collection

import io.wid.dearby.application.collection.CollectionInstructionService
import io.wid.dearby.application.collection.CollectionReviewService
import io.wid.dearby.application.collection.CollectionService
import io.wid.dearby.application.collection.CollectorTokenService
import io.wid.dearby.domain.collection.AccuracySplit
import io.wid.dearby.domain.collection.CollectedActivity
import io.wid.dearby.domain.collection.CollectionInstruction
import io.wid.dearby.domain.collection.CollectionLabel
import io.wid.dearby.domain.collection.CollectionOptimization
import io.wid.dearby.domain.collection.CollectionSettings
import io.wid.dearby.domain.collection.CollectorToken
import io.wid.dearby.domain.collection.InstructionActivation
import io.wid.dearby.domain.collection.InstructionScope
import io.wid.dearby.domain.collection.ItemStatus
import io.wid.dearby.domain.collection.OptimizationStatus
import io.wid.dearby.domain.collection.RunStatus
import io.wid.dearby.domain.collection.RunTrigger
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

// 자동 수집 API의 요청 · 응답 모양(docs/api/collection.md). 수집한 값(CollectedActivity)은 올라온 모양 그대로 싣는다

// 기록에 남은 사람(운영자). id는 계정 id, handle · name은 지금 프로필의 핸들 · 닉네임이다. 프로필이 없거나 탈퇴했으면 handle · name이 null이다.
// 계정 자체가 없으면(id 칸이 null이면) 이 객체도 null이다
data class PersonResponse(val id: UUID, val handle: String?, val name: String?)

// 응답 하나에 나오는 사람들의 프로필(id → 사람). 없는 id는 handle · name이 null인 사람으로 돌려준다
class People(private val profiles: Map<UUID, PersonResponse> = emptyMap()) {
    fun of(id: UUID?): PersonResponse? = id?.let { profiles[it] ?: PersonResponse(it, null, null) }
}

data class SettingsRequest(
    val enabled: Boolean,
    val intervalDays: Int = CollectionSettings.DEFAULT_INTERVAL_DAYS,
    val sourceUrls: List<String> = emptyList(),
    val autoPublish: Boolean = false,
)

data class SettingsResponse(
    val programId: UUID,
    val enabled: Boolean,
    val intervalDays: Int,
    val sourceUrls: List<String>,
    val autoPublish: Boolean,
    val requestedAt: OffsetDateTime?,
    val updatedAt: OffsetDateTime?,
) {
    companion object {
        fun from(settings: CollectionSettings) = SettingsResponse(
            settings.programId,
            settings.enabled,
            settings.intervalDays,
            settings.sourceUrls,
            settings.autoPublish,
            settings.requestedAt,
            settings.updatedAt,
        )
    }
}

data class OverviewResponse(
    val programId: UUID,
    val programName: String?,
    val settings: SettingsResponse,
    val lastRun: RunResponse?,
    val pendingCount: Int,
) {
    companion object {
        fun from(overview: CollectionService.Overview) = OverviewResponse(
            overview.settings.programId,
            overview.program?.program?.name,
            SettingsResponse.from(overview.settings),
            overview.lastRun?.let {
                val programName = overview.program?.program?.name
                RunResponse.from(CollectionService.RunSummary(it, programName, overview.lastRunItemCounts))
            },
            overview.pending,
        )
    }
}

// uploadedCount는 서버가 받은 결과 수(상태 합), itemCounts는 상태별 수
data class RunResponse(
    val id: UUID,
    val programId: UUID,
    val programName: String?,
    val runDate: LocalDate,
    val trigger: RunTrigger,
    val status: RunStatus,
    val startedAt: OffsetDateTime,
    val finishedAt: OffsetDateTime?,
    val foundCount: Int,
    val rejectedCount: Int,
    val uploadedCount: Int,
    val itemCounts: Map<ItemStatus, Int>,
    val error: String?,
    val model: String?,
    val commonInstructionId: UUID?,
    val programInstructionId: UUID?,
    val stats: Map<String, Any?>?,
) {
    companion object {
        fun from(summary: CollectionService.RunSummary) = with(summary.run) {
            RunResponse(
                id, programId, summary.programName, runDate, trigger, status, startedAt, finishedAt, foundCount,
                rejectedCount, summary.itemCounts.values.sum(), summary.itemCounts, error, model, commonInstructionId,
                programInstructionId, stats,
            )
        }
    }
}

data class RunListResponse(val items: List<RunResponse>, val totalCount: Int)

data class LabelResponse(
    val verdict: String,
    val correctedFields: List<String>,
    val correct: CollectedActivity,
    val comment: String?,
    val labelledBy: UUID?,
    val labelledByUser: PersonResponse?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
) {
    companion object {
        fun from(label: CollectionLabel, people: People) = LabelResponse(
            label.verdict.name,
            label.correctedFields.map { it.key },
            label.correct,
            label.comment,
            label.labelledBy,
            people.of(label.labelledBy),
            label.createdAt,
            label.updatedAt,
        )
    }
}

data class ItemResponse(
    val id: UUID,
    val runId: UUID,
    val programId: UUID,
    val programName: String?,
    val activityId: UUID?,
    val kind: String,
    val status: ItemStatus,
    val roundKey: String?,
    val name: String,
    val sourceUrl: String,
    val evidenceQuote: String?,
    val collected: CollectedActivity,
    val effective: CollectedActivity,
    val autoCorrectedFields: List<String>,
    val error: String?,
    val collectedAt: OffsetDateTime,
    val createdAt: OffsetDateTime,
    val decidedAt: OffsetDateTime?,
    val decidedBy: UUID?,
    val decidedByUser: PersonResponse?,
    val label: LabelResponse?,
    // 근거 구절이 그 실행에서 받은 페이지에 있었는지. false면 "근거 미확인"(어드민이 표시), null은 대조하지 않은 옛 결과
    val evidenceVerified: Boolean?,
    // 같은 기수의 앞 결과와 견준 것(다시 수집한 결과). 앞 결과도 앞선 정답 라벨도 없으면 null
    val comparison: ComparisonResponse?,
) {
    companion object {
        fun from(view: CollectionReviewService.ItemView, people: People) = with(view.item) {
            ItemResponse(
                id, runId, programId, view.programName, activityId, kind.name, status, roundKey, name, sourceUrl,
                evidenceQuote, collected, effective, autoCorrectedFields.map { it.key }, error, collectedAt, createdAt,
                decidedAt, decidedBy, people.of(decidedBy), view.label?.let { LabelResponse.from(it, people) },
                evidenceVerified, view.comparison?.let(ComparisonResponse::from),
            )
        }
    }
}

data class ItemListResponse(val items: List<ItemResponse>, val totalCount: Int)

// correct: 정답 전체(없으면 원본 그대로), markedCorrect: "이 결과는 맞음", comment: 글 피드백
data class LabelRequest(
    val correct: CollectedActivity? = null,
    val markedCorrect: Boolean = false,
    val comment: String? = null,
)

data class InstructionResponse(
    val id: UUID,
    val scope: InstructionScope,
    val programId: UUID?,
    val version: Int,
    val body: String,
    val status: String,
    val source: String,
    val baseId: UUID?,
    val optimizationId: UUID?,
    val note: String?,
    val createdBy: UUID?,
    val createdByUser: PersonResponse?,
    val createdAt: OffsetDateTime,
    val activatedAt: OffsetDateTime?,
) {
    companion object {
        fun from(instruction: CollectionInstruction, people: People) = with(instruction) {
            InstructionResponse(
                id, scope, programId, version, body, status.name, source.name, baseId, optimizationId, note, createdBy,
                people.of(createdBy), createdAt, activatedAt,
            )
        }
    }
}

data class ActivationResponse(
    val id: UUID,
    val instructionId: UUID,
    val previousId: UUID?,
    val activatedBy: UUID?,
    val activatedByUser: PersonResponse?,
    val activatedAt: OffsetDateTime,
) {
    companion object {
        fun from(activation: InstructionActivation, people: People) = with(activation) {
            ActivationResponse(id, instructionId, previousId, activatedBy, people.of(activatedBy), activatedAt)
        }
    }
}

data class InstructionHistoryResponse(
    val versions: List<InstructionResponse>,
    val activations: List<ActivationResponse>,
) {
    companion object {
        fun from(history: CollectionInstructionService.History, people: People) = InstructionHistoryResponse(
            history.versions.map { InstructionResponse.from(it, people) },
            history.activations.map { ActivationResponse.from(it, people) },
        )
    }
}

data class InstructionRequest(
    val scope: InstructionScope,
    val programId: UUID? = null,
    val body: String,
    val note: String? = null,
    val activate: Boolean = false,
)

data class OptimizationRequest(val programId: UUID? = null)

data class OptimizationResponse(
    val id: UUID,
    val programId: UUID?,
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
    val requestedBy: UUID?,
    val requestedByUser: PersonResponse?,
    val requestedAt: OffsetDateTime,
    val startedAt: OffsetDateTime?,
    val finishedAt: OffsetDateTime?,
) {
    companion object {
        fun from(optimization: CollectionOptimization, people: People) = with(optimization) {
            OptimizationResponse(
                id, programId, status, baseInstructionId, candidateInstructionId, labelCount, trainCount, holdoutCount,
                fewLabels, baseline, candidate, note, error, requestedBy, people.of(requestedBy), requestedAt,
                startedAt, finishedAt,
            )
        }
    }
}

data class RunAccuracyResponse(
    val runId: UUID,
    val runDate: LocalDate,
    val labelled: Int,
    val compared: Int,
    val correct: Int,
    val accuracy: Double?,
    val commonVersion: Int?,
    val programVersion: Int?,
)

data class AccuracyResponse(val runs: List<RunAccuracyResponse>, val optimizations: List<OptimizationResponse>) {
    companion object {
        fun from(accuracy: CollectionReviewService.Accuracy, people: People) = AccuracyResponse(
            accuracy.runs.map {
                RunAccuracyResponse(
                    it.runId,
                    it.runDate,
                    it.labelled,
                    it.compared,
                    it.correct,
                    if (it.compared == 0) null else it.correct.toDouble() / it.compared,
                    it.commonVersion,
                    it.programVersion,
                )
            },
            accuracy.optimizations.map { OptimizationResponse.from(it, people) },
        )
    }
}

data class TokenRequest(val name: String)

// token은 발급 응답에만 있다
data class TokenResponse(
    val id: UUID,
    val name: String,
    val hint: String,
    val createdAt: OffsetDateTime,
    val lastUsedAt: OffsetDateTime?,
    val revokedAt: OffsetDateTime?,
    val token: String? = null,
) {
    companion object {
        fun from(token: CollectorToken, value: String? = null) = TokenResponse(
            token.id,
            token.name,
            token.tokenHint,
            token.createdAt,
            token.lastUsedAt,
            token.revokedAt,
            value,
        )

        fun issued(issued: CollectorTokenService.Issued) = from(issued.token, issued.value)
    }
}
