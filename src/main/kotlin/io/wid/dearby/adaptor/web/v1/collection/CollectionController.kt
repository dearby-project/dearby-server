package io.wid.dearby.adaptor.web.v1.collection

import io.wid.dearby.application.collection.CollectionInstructionService
import io.wid.dearby.application.collection.CollectionLearningService
import io.wid.dearby.application.collection.CollectionLoopService
import io.wid.dearby.application.collection.CollectionReviewService
import io.wid.dearby.application.collection.CollectionService
import io.wid.dearby.application.collection.CollectorTokenService
import io.wid.dearby.domain.collection.CollectionInstruction
import io.wid.dearby.domain.collection.CollectionOptimization
import io.wid.dearby.domain.collection.InstructionScope
import io.wid.dearby.domain.collection.ItemStatus
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 자동 수집의 운영자 API(docs/api/collection.md). 모두 운영자(ADMIN)만: 시리즈의 수집 설정 · 지금 수집하기, 실행 기록, 결과 확인 · 공개 · 정답 라벨,
// 확인하며 되풀이하기의 흐름 상태 · 방법 알아내기 · 힌트, 지침 판 · 적용 · 되돌리기, 최적화 요청 · 결과, 일치율 추이, 배치의 서비스 토큰 발급 · 거두기
@RestController
@RequestMapping("/v1")
@RolesAllowed(UserRole.Name.ADMIN)
@Suppress("TooManyFunctions") // 엔드포인트마다 하나다
class CollectionController(
    private val collectionService: CollectionService,
    private val reviewService: CollectionReviewService,
    private val instructionService: CollectionInstructionService,
    private val tokenService: CollectorTokenService,
    private val learningService: CollectionLearningService,
    private val loopService: CollectionLoopService,
    private val people: CollectionPeople,
) {

    @GetMapping("/collection/programs")
    fun overview() = collectionService.overview().map(OverviewResponse::from)

    @GetMapping("/programs/{id}/collection")
    fun settings(@PathVariable("id") programId: UUID) = SettingsResponse.from(collectionService.settings(programId))

    @PutMapping("/programs/{id}/collection")
    fun saveSettings(@PathVariable("id") programId: UUID, @RequestBody request: SettingsRequest, user: User) =
        SettingsResponse.from(
            collectionService.saveSettings(
                programId,
                request.enabled,
                request.intervalDays,
                request.sourceUrls,
                request.autoPublish,
                user.id,
            ),
        )

    @PostMapping("/programs/{id}/collection/requests")
    fun requestNow(@PathVariable("id") programId: UUID, user: User) =
        SettingsResponse.from(collectionService.requestNow(programId, user.id))

    // 확인하며 되풀이하기의 흐름 상태(어드민의 한 시리즈 화면)
    @GetMapping("/collection/programs/{id}/loop")
    fun loop(@PathVariable("id") programId: UUID) = loopService.loop(programId).let { loop ->
        LoopResponse.from(
            loop,
            people.of(
                loop.items.flatMap { listOf(it.item.decidedBy, it.label?.labelledBy) } +
                    listOf(loop.latestLearning?.requestedBy, loop.programInstruction?.createdBy) +
                    loop.hintsNeeded.map { it.hint?.updatedBy },
            ),
        )
    }

    @GetMapping("/collection/learnings")
    fun learnings(@RequestParam("programId") programId: UUID) = learningService.learnings(programId).let { list ->
        val names = people.of(list.map { it.requestedBy })
        list.map { LearningResponse.from(it, names) }
    }

    @GetMapping("/collection/learnings/{id}")
    fun learning(@PathVariable("id") id: UUID) = learningService.learning(id).let {
        LearningResponse.from(it, people.of(listOf(it.requestedBy)))
    }

    @GetMapping("/programs/{id}/collection/hints")
    fun hints(@PathVariable("id") programId: UUID) = learningService.hints(programId).let { list ->
        val names = people.of(list.map { it.hint?.updatedBy })
        list.map { HintStatusResponse.from(it, names) }
    }

    @PutMapping("/programs/{id}/collection/hints/{field}")
    fun saveHint(
        @PathVariable("id") programId: UUID,
        @PathVariable("field") field: String,
        @RequestBody request: HintRequest,
        user: User,
    ) = hintResponse(learningService.saveHint(programId, field, request.body, user.id))

    @DeleteMapping("/programs/{id}/collection/hints/{field}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteHint(@PathVariable("id") programId: UUID, @PathVariable("field") field: String, user: User) =
        learningService.deleteHint(programId, field, user.id)

    @PostMapping("/programs/{id}/collection/hints/{field}/dismiss")
    fun dismissHint(@PathVariable("id") programId: UUID, @PathVariable("field") field: String, user: User) =
        hintResponse(learningService.dismissHint(programId, field, user.id))

    @GetMapping("/collection/runs")
    fun runs(
        @RequestParam("programId", required = false) programId: UUID?,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
    ) = collectionService.runs(programId, page, size).let { result ->
        RunListResponse(result.runs.map(RunResponse::from), result.totalCount)
    }

    @GetMapping("/collection/runs/{id}")
    fun run(@PathVariable("id") runId: UUID) = RunResponse.from(collectionService.run(runId))

    @GetMapping("/collection/items")
    fun items(
        @RequestParam("programId", required = false) programId: UUID?,
        @RequestParam("status", required = false) status: ItemStatus?,
        @RequestParam("runId", required = false) runId: UUID?,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
    ) = reviewService.items(programId, status, runId, page, size).let { result ->
        val names = people.of(result.items.flatMap { listOf(it.item.decidedBy, it.label?.labelledBy) })
        ItemListResponse(result.items.map { ItemResponse.from(it, names) }, result.totalCount)
    }

    @GetMapping("/collection/items/{id}")
    fun item(@PathVariable("id") id: UUID) = itemResponse(reviewService.item(id))

    @PostMapping("/collection/items/{id}/publish")
    fun publish(@PathVariable("id") id: UUID, user: User) = itemResponse(reviewService.publish(id, user))

    @PostMapping("/collection/items/{id}/dismiss")
    fun dismiss(@PathVariable("id") id: UUID, user: User) = itemResponse(reviewService.dismiss(id, user))

    @PutMapping("/collection/items/{id}/label")
    fun label(@PathVariable("id") id: UUID, @RequestBody request: LabelRequest, user: User) =
        itemResponse(reviewService.label(id, request.correct, request.markedCorrect, request.comment, user))

    @DeleteMapping("/collection/items/{id}/label")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteLabel(@PathVariable("id") id: UUID) = reviewService.deleteLabel(id)

    @GetMapping("/collection/instructions")
    fun instructions(
        @RequestParam("scope") scope: InstructionScope,
        @RequestParam("programId", required = false) programId: UUID?,
    ) = instructionService.history(scope, programId).let { history ->
        InstructionHistoryResponse.from(
            history,
            people.of(history.versions.map { it.createdBy } + history.activations.map { it.activatedBy }),
        )
    }

    @PostMapping("/collection/instructions")
    @ResponseStatus(HttpStatus.CREATED)
    fun createInstruction(@RequestBody request: InstructionRequest, user: User) = instructionResponse(
        instructionService.create(
            request.scope,
            request.programId,
            request.body,
            request.note,
            request.activate,
            user.id,
        ),
    )

    @GetMapping("/collection/instructions/{id}")
    fun instruction(@PathVariable("id") id: UUID) = instructionResponse(instructionService.instruction(id))

    @PostMapping("/collection/instructions/{id}/activate")
    fun activate(@PathVariable("id") id: UUID, user: User) =
        instructionResponse(instructionService.activate(id, user.id))

    @PostMapping("/collection/instructions/{id}/discard")
    fun discard(@PathVariable("id") id: UUID) = instructionResponse(instructionService.discard(id))

    @GetMapping("/collection/optimizations")
    fun optimizations(@RequestParam("programId", required = false) programId: UUID?) =
        instructionService.optimizations(programId).let { list ->
            val names = people.of(list.map { it.requestedBy })
            list.map { OptimizationResponse.from(it, names) }
        }

    @PostMapping("/collection/optimizations")
    @ResponseStatus(HttpStatus.CREATED)
    fun requestOptimization(@RequestBody request: OptimizationRequest, user: User) =
        optimizationResponse(instructionService.requestOptimization(request.programId, user.id))

    @GetMapping("/collection/optimizations/{id}")
    fun optimization(@PathVariable("id") id: UUID) = optimizationResponse(instructionService.optimization(id))

    @GetMapping("/collection/accuracy")
    fun accuracy(@RequestParam("programId", required = false) programId: UUID?) =
        reviewService.accuracy(programId).let { accuracy ->
            AccuracyResponse.from(accuracy, people.of(accuracy.optimizations.map { it.requestedBy }))
        }

    @GetMapping("/collector-tokens")
    fun tokens() = tokenService.list().map { TokenResponse.from(it) }

    @PostMapping("/collector-tokens")
    @ResponseStatus(HttpStatus.CREATED)
    fun issueToken(@RequestBody request: TokenRequest, user: User) =
        TokenResponse.issued(tokenService.issue(request.name, user.id))

    @DeleteMapping("/collector-tokens/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revokeToken(@PathVariable("id") id: UUID) = tokenService.revoke(id)

    private fun itemResponse(view: CollectionReviewService.ItemView) =
        ItemResponse.from(view, people.of(listOf(view.item.decidedBy, view.label?.labelledBy)))

    private fun hintResponse(status: CollectionLearningService.HintStatus) =
        HintStatusResponse.from(status, people.of(listOf(status.hint?.updatedBy)))

    private fun instructionResponse(instruction: CollectionInstruction) =
        InstructionResponse.from(instruction, people.of(listOf(instruction.createdBy)))

    private fun optimizationResponse(optimization: CollectionOptimization) =
        OptimizationResponse.from(optimization, people.of(listOf(optimization.requestedBy)))
}
