package io.wid.dearby.batch.collect

import io.wid.dearby.batch.CollectorProperties
import io.wid.dearby.batch.agent.ActivityAgent
import io.wid.dearby.batch.agent.AgentAuthException
import io.wid.dearby.batch.agent.AgentRun
import io.wid.dearby.batch.agent.AgentToolbox
import io.wid.dearby.batch.api.CollectorApi
import io.wid.dearby.batch.fetch.BrowserRenderer
import io.wid.dearby.batch.fetch.PageFetcher
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

// 시리즈 하나의 수집(docs/api/collection.md "흐름"): context → 실행 열기 → Claude(도구: fetch_page · submit_activity · finish) → 실행 닫기.
// submit_activity 한 번이 곧 업로드 API 한 번이고, 서버의 거절 이유(400 detail)를 그대로 Claude에게 돌려준다.
// 실행을 연 뒤의 실패는 실행 기록에 FAILED와 이유로 남긴다(다음 시리즈는 스케줄러가 이어서 돈다)
@Component
class CollectionRunner(
    private val api: CollectorApi,
    private val agent: ActivityAgent,
    private val fetcher: PageFetcher,
    private val renderer: BrowserRenderer,
    private val properties: CollectorProperties,
    private val json: JsonMapper,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun collect(due: CollectorApi.DueProgram) {
        val context = api.context(due.programId)
        val common = context.path("commonInstruction")
        val program = context.path("programInstruction")
        val run = try {
            api.startRun(
                mapOf(
                    "programId" to due.programId,
                    "trigger" to due.trigger,
                    "model" to agent.model,
                    "commonInstructionId" to id(common),
                    "programInstructionId" to id(program),
                ),
            )
        } catch (e: CollectorApi.ApiException) {
            if (e.code == "ALREADY_COLLECTED_TODAY") {
                log.info("{}: 오늘 이미 수집함", due.name)
                return
            }
            throw e
        }
        val runId = run.path("id").asString()
        val toolbox = AgentToolbox(
            fetcher,
            { input, verified -> upload(runId, input, verified) },
            properties.maxPages,
            renderer.takeIf { it.problem() == null },
        )
        val prompts = CollectionPrompts(json, properties.maxPages, properties.maxTurns)
        val system = common.path("body").asString("").ifBlank { CollectionPrompts.FALLBACK_SYSTEM }
        val started = System.currentTimeMillis()
        val request = prompts.request(context, properties.feedbackMaxChars)
        log.debug("{} 요청:\n{}", due.name, request)
        val outcome = try {
            runCatching { agent.collect(system, request, toolbox) }
        } finally {
            renderer.close() // 렌더링을 썼으면 브라우저를 내린다
        }
        val stats = stats(toolbox, outcome.getOrNull(), started)
        val error = outcome.exceptionOrNull()
        api.finishRun(
            runId,
            mapOf(
                "status" to if (error == null) "SUCCEEDED" else "FAILED",
                "foundCount" to toolbox.submitted,
                "rejectedCount" to toolbox.rejected,
                "error" to error?.let { "${it.javaClass.simpleName}: ${it.message.orEmpty()}".take(ERROR_CHARS) },
                "stats" to stats,
            ),
        )
        if (error is AgentAuthException) throw error // 실행은 FAILED로 닫았다. 스케줄러가 남은 시리즈를 열지 않는다
        if (error != null) {
            log.warn("{}: 수집 실패", due.name, error)
        } else {
            log.info("{}: 찾음 {} · 거절 {} · 페이지 {}", due.name, toolbox.submitted, toolbox.rejected, toolbox.pages)
        }
    }

    // 업로드 API 한 번. 받으면 결과 상태를, 거절(4xx)이면 서버의 이유를 Claude에게 돌려준다. 토큰이 틀리면(401) 실행을 멈춘다
    private fun upload(runId: String, input: JsonNode, evidenceVerified: Boolean): AgentToolbox.Result {
        val body = mapOf(
            "roundKey" to input.path("roundKey").takeIf { it.isString }?.asString(),
            "sourceUrl" to input.path("sourceUrl").asString(),
            "evidenceQuote" to input.path("evidenceQuote").takeIf { it.isString }?.asString(),
            "collectedAt" to OffsetDateTime.now().toString(),
            "activity" to input.path("activity"),
            "evidenceVerified" to evidenceVerified,
        )
        val response = api.send("POST", "/v1/collector/runs/$runId/items", body)
        if (response.status ==
            UNAUTHORIZED
        ) {
            throw CollectorApi.ApiException(response.status, response.detail, response.code)
        }
        if (!response.ok) {
            val code = response.code?.let { " ($it)" }.orEmpty()
            return AgentToolbox.Result("거절됨$code: ${response.detail}", true)
        }
        val result = response.body!!
        val corrected = result.path("autoCorrectedFields").values().map { it.asString() }
        val text = buildString {
            append("받음: ${KIND[result.path("kind").asString("")] ?: result.path("kind").asString("")}")
            append(" · ${STATUS[result.path("status").asString("")] ?: result.path("status").asString("")}")
            if (corrected.isNotEmpty()) append("\n지난 정답 라벨로 서버가 고친 칸: ${corrected.joinToString(", ")}")
            result.path("error").takeIf { it.isString }?.let { append("\n반영 실패: ${it.asString()}") }
        }
        return AgentToolbox.Result(text, false)
    }

    // 실행 stats(docs/api/collection.md "실행 stats")
    private fun stats(toolbox: AgentToolbox, run: AgentRun?, started: Long) = buildMap<String, Any?> {
        put("durationMs", System.currentTimeMillis() - started)
        put("pages", toolbox.pages)
        put("renderedPages", toolbox.rendered)
        put("evidence", toolbox.evidenceStats())
        put("stopReason", toolbox.finished?.let { "finish: $it" } ?: "finish 없이 끝남")
        put("calls", toolbox.calls.map { mapOf("name" to it.name, "url" to it.url, "result" to it.result) })
        run?.let {
            put("turns", it.turns)
            put("costUsd", it.costUsd)
            put("maxTurnsHit", it.maxTurnsHit)
            put("usage", it.usage)
            if (it.maxTurnsHit) put("stopReason", "차례 한도(${properties.maxTurns})")
        }
    }

    private fun id(instruction: JsonNode): String? = instruction.path("id").takeIf { it.isString }?.asString()

    private companion object {
        const val UNAUTHORIZED = 401
        const val ERROR_CHARS = 1000
        val KIND = mapOf("NEW" to "새 기수", "UPDATE" to "이미 있는 기수")
        val STATUS = mapOf(
            "PENDING" to "운영자 확인 대기",
            "APPLIED" to "활동에 반영됨",
            "UNCHANGED" to "바뀐 것 없음",
        )
    }
}
