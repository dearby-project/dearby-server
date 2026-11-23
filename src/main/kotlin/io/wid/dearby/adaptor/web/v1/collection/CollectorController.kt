package io.wid.dearby.adaptor.web.v1.collection

import io.wid.dearby.adaptor.web.v1.collection.CollectorDtos.ContextResponse
import io.wid.dearby.adaptor.web.v1.collection.CollectorDtos.DatasetResponse
import io.wid.dearby.adaptor.web.v1.collection.CollectorDtos.DueResponse
import io.wid.dearby.adaptor.web.v1.collection.CollectorDtos.FinishRunRequest
import io.wid.dearby.adaptor.web.v1.collection.CollectorDtos.LearningResultRequest
import io.wid.dearby.adaptor.web.v1.collection.CollectorDtos.LearningTaskResponse
import io.wid.dearby.adaptor.web.v1.collection.CollectorDtos.OptimizationResultRequest
import io.wid.dearby.adaptor.web.v1.collection.CollectorDtos.StartRunRequest
import io.wid.dearby.adaptor.web.v1.collection.CollectorDtos.SubmitResponse
import io.wid.dearby.adaptor.web.v1.collection.CollectorDtos.UploadRequest
import io.wid.dearby.application.collection.CollectionInstructionService
import io.wid.dearby.application.collection.CollectionLearningService
import io.wid.dearby.application.collection.CollectionService
import io.wid.dearby.application.collection.CollectionUploadService
import jakarta.annotation.security.PermitAll
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 수집 배치가 부르는 API(docs/api/collection.md "배치 API"). 사람 로그인이 아니라 서비스 토큰(X-Collector-Token)으로 부르므로
// 핸들러는 @PermitAll이고 모든 핸들러가 CollectorClient 인자를 받아 토큰을 확인한다(없거나 틀리면 401)
@RestController
@RequestMapping("/v1/collector")
@PermitAll
class CollectorController(
    private val collectionService: CollectionService,
    private val uploadService: CollectionUploadService,
    private val instructionService: CollectionInstructionService,
    private val learningService: CollectionLearningService,
) {

    // 돌 시리즈(정기 주기가 지났거나 운영자가 수집을 요청한 것). manualOnly면 운영자 요청만(배치의 짧은 확인)
    @GetMapping("/due")
    fun due(
        @Suppress("UNUSED_PARAMETER") client: CollectorClient,
        @RequestParam("manualOnly", defaultValue = "false") manualOnly: Boolean,
    ) = collectionService.due(manualOnly).map(DueResponse::from)

    // 한 시리즈의 수집 맥락: 지침(공통 · 시리즈), 지난 피드백 · 정답 라벨, 이미 있는 기수
    @GetMapping("/programs/{id}/context")
    fun context(
        @Suppress("UNUSED_PARAMETER") client: CollectorClient,
        @PathVariable("id") programId: UUID,
        @RequestParam("feedbackLimit", defaultValue = "10") feedbackLimit: Int,
    ) = ContextResponse.from(collectionService.context(programId, feedbackLimit))

    @PostMapping("/runs")
    @ResponseStatus(HttpStatus.CREATED)
    fun startRun(
        @Suppress("UNUSED_PARAMETER") client: CollectorClient,
        @RequestBody request: StartRunRequest,
    ): RunResponse {
        val run = collectionService.startRun(
            request.programId,
            request.trigger,
            request.model,
            request.commonInstructionId,
            request.programInstructionId,
        )
        return RunResponse.from(collectionService.run(run.id))
    }

    // 기수 하나를 올린다. 값이 틀리면 칸 이름을 단 400이고, 배치는 그 detail을 Claude에게 돌려준다
    @PostMapping("/runs/{id}/items")
    @ResponseStatus(HttpStatus.CREATED)
    fun submit(
        @Suppress("UNUSED_PARAMETER") client: CollectorClient,
        @PathVariable("id") runId: UUID,
        @RequestBody request: UploadRequest,
    ) = SubmitResponse.from(uploadService.submit(runId, request.toUpload()))

    @PostMapping("/runs/{id}/finish")
    fun finishRun(
        @Suppress("UNUSED_PARAMETER") client: CollectorClient,
        @PathVariable("id") runId: UUID,
        @RequestBody request: FinishRunRequest,
    ): RunResponse {
        collectionService.finishRun(
            runId,
            request.status,
            request.foundCount,
            request.rejectedCount,
            request.error,
            request.stats,
        )
        return RunResponse.from(collectionService.run(runId))
    }

    // 기다리는 방법 알아내기 하나를 가져간다. 없으면 204
    @PostMapping("/learnings/claim")
    fun claimLearning(@Suppress("UNUSED_PARAMETER") client: CollectorClient): ResponseEntity<LearningTaskResponse> =
        learningService.claim()?.let { ResponseEntity.ok(LearningTaskResponse.from(it)) }
            ?: ResponseEntity.noContent().build()

    @PostMapping("/learnings/{id}/result")
    fun learningResult(
        @Suppress("UNUSED_PARAMETER") client: CollectorClient,
        @PathVariable("id") id: UUID,
        @RequestBody request: LearningResultRequest,
    ) = LearningResponse.from(
        learningService.finish(id, request.fields, request.model, request.stats, request.error),
        People(),
    )

    // 기다리는 최적화 하나를 가져간다. 없으면 204
    @PostMapping("/optimizations/claim")
    fun claim(@Suppress("UNUSED_PARAMETER") client: CollectorClient): ResponseEntity<DatasetResponse> =
        instructionService.claim()?.let { ResponseEntity.ok(DatasetResponse.from(it)) }
            ?: ResponseEntity.noContent().build()

    @PostMapping("/optimizations/{id}/result")
    fun optimizationResult(
        @Suppress("UNUSED_PARAMETER") client: CollectorClient,
        @PathVariable("id") id: UUID,
        @RequestBody request: OptimizationResultRequest,
    ) = OptimizationResponse.from(
        instructionService.finishOptimization(
            id,
            request.status,
            request.baseline,
            request.candidate,
            request.candidateBody,
            request.trainCount,
            request.holdoutCount,
            request.note,
            request.error,
        ),
        People(), // 배치 응답에는 사람 이름을 채우지 않는다
    )
}
