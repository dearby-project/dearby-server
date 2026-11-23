package io.wid.dearby.adaptor.web.v1.collection

import io.wid.dearby.application.collection.CollectedConversion
import io.wid.dearby.application.collection.CollectionInstructionService
import io.wid.dearby.application.collection.CollectionLearningService
import io.wid.dearby.application.collection.CollectionService
import io.wid.dearby.application.collection.CollectionUploadService
import io.wid.dearby.domain.collection.AccuracySplit
import io.wid.dearby.domain.collection.CollectedActivity
import io.wid.dearby.domain.collection.CollectedField
import io.wid.dearby.domain.collection.CollectionInstruction
import io.wid.dearby.domain.collection.CollectionItem
import io.wid.dearby.domain.collection.FieldMethods
import io.wid.dearby.domain.collection.ItemStatus
import io.wid.dearby.domain.collection.LearnedField
import io.wid.dearby.domain.collection.OptimizationStatus
import io.wid.dearby.domain.collection.RunStatus
import io.wid.dearby.domain.collection.RunTrigger
import java.time.OffsetDateTime
import java.util.UUID

// 배치 API(/v1/collector/**)의 요청 · 응답 모양(docs/api/collection.md "배치 API")
object CollectorDtos {

    data class DueResponse(val programId: UUID, val name: String, val trigger: RunTrigger) {
        companion object {
            fun from(due: CollectionService.DueProgram) = DueResponse(due.programId, due.name, due.trigger)
        }
    }

    data class InstructionBrief(val id: UUID, val version: Int, val body: String) {
        companion object {
            fun from(instruction: CollectionInstruction) =
                InstructionBrief(instruction.id, instruction.version, instruction.body)
        }
    }

    data class ProgramBrief(
        val id: UUID,
        val name: String,
        val kind: String,
        val description: String?,
        val websiteUrl: String?,
        val organizationName: String?,
    )

    data class Correction(val field: String, val collected: Any?, val correct: Any?)

    // 지난 수집의 피드백 하나: 원본값 → 정답 쌍(고친 칸), 글 피드백
    data class FeedbackResponse(
        val itemId: UUID,
        val activityName: String,
        val sourceUrl: String,
        val verdict: String,
        val comment: String?,
        val corrections: List<Correction>,
        val labelledAt: OffsetDateTime,
    )

    data class KnownActivity(val id: UUID, val activity: CollectedActivity)

    // 운영자 힌트(칸별)
    data class HintBrief(val field: String, val body: String)

    // 바로 앞 수집 결과의 글 칸(반영할 값 effective: 정답 · 같은 실수 보정이 들어간 값)
    data class PreviousResult(
        val itemId: UUID,
        val name: String,
        val roundKey: String?,
        val description: String?,
        val eligibility: List<String>,
        val preferredEligibility: List<String>,
        val fee: String?,
        val benefits: List<String>,
    )

    data class ContextResponse(
        val program: ProgramBrief,
        val sourceUrls: List<String>,
        val commonInstruction: InstructionBrief?,
        val programInstruction: InstructionBrief?,
        val feedback: List<FeedbackResponse>,
        val knownActivities: List<KnownActivity>,
        val hints: List<HintBrief>,
        val previousResults: List<PreviousResult>,
    ) {
        companion object {
            fun from(context: CollectionService.Context): ContextResponse {
                val program = context.program.program
                return ContextResponse(
                    program = ProgramBrief(
                        program.id,
                        program.name,
                        program.kind.name,
                        program.description,
                        program.websiteUrl,
                        context.program.organization?.organization?.organization?.name,
                    ),
                    sourceUrls = context.settings.sourceUrls,
                    commonInstruction = context.commonInstruction?.let(InstructionBrief::from),
                    programInstruction = context.programInstruction?.let(InstructionBrief::from),
                    feedback = context.feedback.map { (label, _) ->
                        FeedbackResponse(
                            itemId = label.itemId,
                            activityName = label.correct.name,
                            sourceUrl = label.sourceUrl,
                            verdict = label.verdict.name,
                            comment = label.comment,
                            corrections = label.correctedFields.map {
                                Correction(it.key, label.original.value(it), label.correct.value(it))
                            },
                            labelledAt = label.updatedAt,
                        )
                    },
                    knownActivities = context.knownActivities.map {
                        KnownActivity(it.id, CollectedConversion.of(it))
                    },
                    hints = context.hints.map { HintBrief(it.field.key, it.body!!) },
                    previousResults = context.previousItems.map { item ->
                        with(item.effective) {
                            PreviousResult(
                                item.id,
                                name,
                                item.roundKey,
                                description,
                                eligibility,
                                preferredEligibility,
                                fee,
                                benefits,
                            )
                        }
                    },
                )
            }
        }
    }

    data class StartRunRequest(
        val programId: UUID,
        val trigger: RunTrigger = RunTrigger.SCHEDULE,
        val model: String? = null,
        val commonInstructionId: UUID? = null,
        val programInstructionId: UUID? = null,
    )

    data class UploadRequest(
        val roundKey: String? = null,
        val sourceUrl: String,
        val evidenceQuote: String? = null,
        val collectedAt: OffsetDateTime? = null,
        val activity: CollectedActivity,
        // 근거 구절 대조 결과(배치). 빼면 null(대조하지 않음)
        val evidenceVerified: Boolean? = null,
    ) {
        fun toUpload() =
            CollectionUploadService.Upload(roundKey, sourceUrl, evidenceQuote, collectedAt, activity, evidenceVerified)
    }

    // 올린 결과: 상태(PENDING · APPLIED · UNCHANGED), 같은 실수로 정답이 덮어쓴 칸, 이어진 활동, 반영 실패 이유
    data class SubmitResponse(
        val itemId: UUID,
        val kind: String,
        val status: ItemStatus,
        val activityId: UUID?,
        val autoCorrectedFields: List<String>,
        val error: String?,
    ) {
        companion object {
            fun from(item: CollectionItem) = SubmitResponse(
                item.id,
                item.kind.name,
                item.status,
                item.activityId,
                item.autoCorrectedFields.map(CollectedField::key),
                item.error,
            )
        }
    }

    data class FinishRunRequest(
        val status: RunStatus,
        val foundCount: Int = 0,
        val rejectedCount: Int = 0,
        val error: String? = null,
        val stats: Map<String, Any?>? = null,
    )

    data class DatasetLabel(
        val itemId: UUID,
        val programId: UUID,
        val programName: String?,
        val sourceUrl: String,
        val sourceUrls: List<String>,
        val roundKey: String?,
        val verdict: String,
        val correctedFields: List<String>,
        val original: CollectedActivity,
        val truth: CollectedActivity,
    )

    data class DatasetResponse(
        val optimizationId: UUID,
        val scope: String,
        val programId: UUID?,
        val fewLabels: Boolean,
        val base: InstructionBrief?,
        val common: InstructionBrief?,
        val programInstructions: Map<UUID, InstructionBrief>,
        val labels: List<DatasetLabel>,
    ) {
        companion object {
            fun from(dataset: CollectionInstructionService.Dataset) = DatasetResponse(
                optimizationId = dataset.optimization.id,
                scope = dataset.scope.name,
                programId = dataset.optimization.programId,
                fewLabels = dataset.optimization.fewLabels,
                base = dataset.base?.let(InstructionBrief::from),
                common = dataset.common?.let(InstructionBrief::from),
                programInstructions = dataset.programInstructions.mapValues { InstructionBrief.from(it.value) },
                labels = dataset.labels.map {
                    DatasetLabel(
                        itemId = it.label.itemId,
                        programId = it.label.programId,
                        programName = it.programName,
                        sourceUrl = it.label.sourceUrl,
                        sourceUrls = it.sourceUrls,
                        roundKey = it.item?.roundKey,
                        verdict = it.label.verdict.name,
                        correctedFields = it.label.correctedFields.map(CollectedField::key),
                        original = it.label.original,
                        truth = it.label.correct,
                    )
                },
            )
        }
    }

    data class OptimizationResultRequest(
        val status: OptimizationStatus,
        val baseline: AccuracySplit? = null,
        val candidate: AccuracySplit? = null,
        val candidateBody: String? = null,
        val trainCount: Int = 0,
        val holdoutCount: Int = 0,
        val note: String? = null,
        val error: String? = null,
    )

    // 방법 알아내기 한 칸: 수집한 값 · 정답 · 운영자 힌트 · 지금 지침에 적힌 그 칸의 방법
    data class LearningField(
        val field: String,
        val label: String,
        val collected: Any?,
        val correct: Any?,
        val hint: String?,
        val currentMethod: String?,
    )

    // 배치가 방법 알아내기에 쓰는 것. pageUrls는 다시 받을 페이지(결과의 출처, 그 실행에서 받은 페이지)
    data class LearningTaskResponse(
        val learningId: UUID,
        val programId: UUID,
        val programName: String,
        val websiteUrl: String?,
        val itemId: UUID,
        val runId: UUID?,
        val roundKey: String?,
        val activityName: String,
        val sourceUrl: String,
        val evidenceQuote: String?,
        val comment: String?,
        val fields: List<LearningField>,
        val pageUrls: List<String>,
        val programInstruction: InstructionBrief?,
    ) {
        companion object {
            fun from(task: CollectionLearningService.Task) = LearningTaskResponse(
                learningId = task.learning.id,
                programId = task.learning.programId,
                programName = task.programName,
                websiteUrl = task.websiteUrl,
                itemId = task.item.id,
                runId = task.item.runId,
                roundKey = task.item.roundKey,
                activityName = task.label.correct.name,
                sourceUrl = task.item.sourceUrl,
                evidenceQuote = task.item.evidenceQuote,
                comment = task.label.comment,
                fields = task.learning.fields.map {
                    LearningField(
                        field = it.key,
                        label = FieldMethods.LABELS[it].orEmpty(),
                        collected = task.label.original.value(it),
                        correct = task.label.correct.value(it),
                        hint = task.hints[it],
                        currentMethod = FieldMethods.methodOf(task.instruction?.body, it),
                    )
                },
                pageUrls = task.pageUrls,
                programInstruction = task.instruction?.let(InstructionBrief::from),
            )
        }
    }

    // fields: 칸마다의 결과(found면 method · quote · pageUrl · whyWrong, 아니면 reason). 페이지를 받지 못하는 등 실패면 error
    data class LearningResultRequest(
        val fields: List<LearnedField> = emptyList(),
        val model: String? = null,
        val stats: Map<String, Any?>? = null,
        val error: String? = null,
    )
}
