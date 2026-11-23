package io.wid.dearby.batch.optimize

import io.wid.dearby.batch.CollectorProperties
import io.wid.dearby.batch.agent.ActivityAgent
import io.wid.dearby.batch.agent.AgentToolbox
import io.wid.dearby.batch.api.CollectorApi
import io.wid.dearby.batch.collect.CollectionPrompts
import io.wid.dearby.batch.fetch.BrowserRenderer
import io.wid.dearby.batch.fetch.PageFetcher
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest

// 수집 지침(스킬) 최적화(docs/api/collection.md "지침 최적화"). 가져간(claim) 요청 하나를
// (a) 라벨 단 출처를 지금 판으로 다시 수집해(올리지 않는 시험 수집) 칸별 일치율을 재고
// (b) 학습용에서 틀린 칸으로 지침 수정안(새 판 본문)을 받아 (c) 새 판으로 다시 잰 뒤 결과를 올린다.
// 후보가 되는지(학습용이 나아지고, 확인용이 있으면 확인용도)는 서버가 한 번 더 본다
@Component
class OptimizationRunner(
    private val api: CollectorApi,
    private val agent: ActivityAgent,
    private val fetcher: PageFetcher,
    private val renderer: BrowserRenderer,
    private val properties: CollectorProperties,
    private val json: JsonMapper,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // 라벨 하나를 한 판으로 잰 결과: 칸별 맞음 · 틀린 칸의 (원본, 정답, 이번 값)
    private data class Score(val label: JsonNode, val fields: Map<String, Boolean>, val collected: JsonNode?)

    private data class Measure(val train: List<Score>, val holdout: List<Score>) {
        fun split(): Map<String, Any?> = mapOf(
            "train" to Accuracy.summarize(train.map { it.fields }),
            "holdout" to if (holdout.isEmpty()) null else Accuracy.summarize(holdout.map { it.fields }),
        )

        @Suppress("UNCHECKED_CAST")
        fun overall(part: String): Double? = (split()[part] as Map<String, Any>?)?.get("overall") as Double?
    }

    // 측정 · 수정안 중 어떤 실패든 FAILED와 그 이유로 올린다(API 서버 오류만 위로 던져 다음 확인 때 다시)
    @Suppress("TooGenericExceptionCaught")
    fun run(dataset: JsonNode) {
        val id = dataset.path("optimizationId").asString()
        val result = try {
            optimize(dataset)
        } catch (e: CollectorApi.ApiException) {
            throw e
        } catch (e: RuntimeException) {
            log.warn("최적화 {} 실패", id, e)
            mapOf(
                "status" to "FAILED",
                "error" to "${e.javaClass.simpleName}: ${e.message.orEmpty()}".take(ERROR_CHARS),
            )
        }
        api.optimizationResult(id, result)
        log.info("최적화 {}: {}", id, result["status"])
    }

    private fun optimize(dataset: JsonNode): Map<String, Any?> {
        val scope = dataset.path("scope").asString("COMMON")
        val fewLabels = dataset.path("fewLabels").asBoolean(false)
        val labels = dataset.path("labels").values().sortedBy { hash(it) }.take(properties.optimizeMaxLabels)
        // 확인용은 라벨 id 해시로 고정(약 30%). 라벨이 적으면 나누지 않고 모두 학습용
        val (holdout, train) = if (fewLabels) {
            emptyList<JsonNode>() to labels
        } else {
            labels.partition {
                hash(it) % PERCENT <
                    HOLDOUT_PERCENT
            }
        }
        val baseBody = dataset.path("base").path("body").asString("")
        val baseline = measure(dataset, scope, baseBody, train, holdout)
        val counts = mapOf("trainCount" to train.size, "holdoutCount" to holdout.size)
        val wrong = baseline.train.filter { score -> score.fields.values.any { !it } }
        val candidateBody = if (wrong.isEmpty()) null else revise(scope, baseBody, dataset, wrong)
        if (candidateBody == null) {
            val note = if (wrong.isEmpty()) "학습용 라벨이 모두 맞아 고칠 것이 없음" else "쓸 만한 수정안을 받지 못함"
            return counts + mapOf("status" to "NO_IMPROVEMENT", "baseline" to baseline.split(), "note" to note)
        }
        val candidate = measure(dataset, scope, candidateBody, train, holdout)
        return counts + mapOf(
            "status" to if (improved(baseline, candidate)) "CANDIDATE" else "NO_IMPROVEMENT",
            "baseline" to baseline.split(),
            "candidate" to candidate.split(),
            "candidateBody" to candidateBody,
            "note" to note(baseline, candidate, wrong.size),
        )
    }

    // 지침 수정안(새 판 본문). 비었거나 지금 판과 같거나 너무 길면 null
    private fun revise(scope: String, baseBody: String, dataset: JsonNode, wrong: List<Score>): String? {
        val reply = agent.revise(REVISE_SYSTEM, revisePrompt(scope, baseBody, dataset, wrong))
        val body = reply.text.substringAfter("<instruction>", "").substringBeforeLast("</instruction>").trim()
        return body.takeIf { it.isNotEmpty() && it != baseBody.trim() && it.length <= MAX_BODY }
    }

    // 서버 CollectionOptimization.improved와 같은 조건
    private fun improved(baseline: Measure, candidate: Measure): Boolean {
        if ((candidate.overall("train") ?: 0.0) <= (baseline.overall("train") ?: 0.0)) return false
        val before = baseline.overall("holdout") ?: return true
        val after = candidate.overall("holdout") ?: return false
        return after > before
    }

    private fun note(baseline: Measure, candidate: Measure, wrong: Int): String {
        val holdout = baseline.overall("holdout")?.let { "확인용 $it → ${candidate.overall("holdout")}" }
            ?: "확인용 없음(라벨이 적음)"
        return "학습용 ${baseline.overall("train")} → ${candidate.overall("train")}, $holdout. " +
            "틀린 칸이 있던 학습용 라벨 ${wrong}개로 고침"
    }

    private fun measure(
        dataset: JsonNode,
        scope: String,
        body: String,
        train: List<JsonNode>,
        holdout: List<JsonNode>,
    ) = Measure(train.map { score(dataset, scope, body, it) }, holdout.map { score(dataset, scope, body, it) })

    // 시험 수집 한 번: 제출은 올리지 않고 모아 두기만 한다. 실패하면 모든 칸이 틀린 것으로 센다
    private fun score(dataset: JsonNode, scope: String, body: String, label: JsonNode): Score {
        val submissions = mutableListOf<JsonNode>()
        val toolbox = AgentToolbox(
            fetcher,
            { input, _ ->
                submissions.add(input.path("activity"))
                AgentToolbox.Result("받음(시험 수집이라 올리지 않음)", false)
            },
            properties.maxPages,
            renderer.takeIf { it.problem() == null },
        )
        val (system, programInstruction) = instructions(dataset, scope, body, label)
        val prompts = CollectionPrompts(json, properties.maxPages, properties.maxTurns)
        try {
            runCatching { agent.collect(system, prompts.trialRequest(label, programInstruction), toolbox) }
                .onFailure { log.warn("시험 수집 실패: {}", label.path("sourceUrl").asString(""), it) }
        } finally {
            renderer.close()
        }
        val truth = label.path("truth")
        val collected = Accuracy.bestMatch(truth, submissions)
        return Score(label, Accuracy.compare(truth, collected), collected)
    }

    // 고치는 범위의 판만 바꿔 끼운다. 공통 지침 최적화면 시스템 프롬프트를, 시리즈 지침 최적화면 요청의 "시리즈 지침"을
    private fun instructions(dataset: JsonNode, scope: String, body: String, label: JsonNode): Pair<String, String?> {
        val programBody = dataset.path("programInstructions").path(label.path("programId").asString("")).path("body")
            .takeIf { it.isString }?.asString()
        val common = dataset.path("common").path("body").takeIf { it.isString }?.asString()
        return if (scope == "COMMON") {
            body.ifBlank { CollectionPrompts.FALLBACK_SYSTEM } to programBody
        } else {
            (common ?: CollectionPrompts.FALLBACK_SYSTEM) to body
        }
    }

    private fun revisePrompt(scope: String, baseBody: String, dataset: JsonNode, wrong: List<Score>) = buildString {
        val target = if (scope ==
            "COMMON"
        ) {
            "모든 시리즈에 쓰는 공통 지침"
        } else {
            "시리즈 \"${dataset.path("labels").path(0).path("programName").asString("")}\"의 시리즈 지침"
        }
        append("고칠 지침: $target\n\n")
        if (scope == "PROGRAM") {
            dataset.path("common").path("body").takeIf { it.isString }?.let {
                append(
                    "함께 쓰는 공통 지침(고치지 않는다):\n<common_instruction>\n${it.asString().take(
                        MAX_CONTEXT,
                    )}\n</common_instruction>\n\n",
                )
            }
        }
        append("<current_instruction>\n$baseBody\n</current_instruction>\n\n")
        append("이 지침으로 다시 수집했을 때 정답과 맞지 않은 칸:\n")
        var size = 0
        for (score in wrong) {
            val label = score.label
            val entry = buildString {
                append("\n- ${label.path("programName").asString("")} · ${label.path("sourceUrl").asString("")}")
                score.fields.filterValues { !it }.keys.forEach { field ->
                    append("\n    - $field: 처음 수집 ${value(label.path("original"), field)}")
                    append(" / 정답 ${value(label.path("truth"), field)} / 이번 ${value(score.collected, field)}")
                }
            }
            if (size + entry.length > MAX_MISTAKES) break
            size += entry.length
            append(entry)
        }
        append("\n\n이 실수들이 다시 나오지 않도록 지침을 고친 새 판 전체를 <instruction>과 </instruction> 사이에 써라.")
    }

    private fun value(activity: JsonNode?, field: String): String {
        val node = activity?.path(field)
        return if (node == null || node.isMissingNode ||
            node.isNull
        ) {
            "없음"
        } else {
            json.writeValueAsString(node).take(MAX_VALUE)
        }
    }

    private fun hash(label: JsonNode): Int {
        val digest = MessageDigest.getInstance("SHA-256").digest(label.path("itemId").asString("").toByteArray())
        return ((digest[0].toInt() and BYTE) shl BYTE_BITS or (digest[1].toInt() and BYTE)) % HASH_RANGE
    }

    private companion object {
        const val HOLDOUT_PERCENT = 30
        const val PERCENT = 100
        const val HASH_RANGE = 1000
        const val BYTE = 0xff
        const val BYTE_BITS = 8
        const val MAX_BODY = 60_000
        const val MAX_CONTEXT = 20_000
        const val MAX_MISTAKES = 20_000
        const val MAX_VALUE = 400
        const val ERROR_CHARS = 1000

        const val REVISE_SYSTEM =
            "너는 Dearby 활동 수집 에이전트의 작업 지침(스킬)을 고치는 편집자다. 지침은 한국어 Markdown이고 Claude가 시스템 프롬프트 · 요청으로 읽는다. " +
                "보여 준 실수(처음 수집 값, 운영자가 정한 정답, 이번 값)가 왜 생겼는지 칸 규칙에서 찾아, 그 규칙을 분명히 하거나 예시를 더한다. " +
                "지침의 짜임과 도구 이름 · 칸 이름 · 값 모양은 그대로 두고, 맞던 규칙은 지우지 않는다. 공통 지침에는 한 시리즈만의 사실을 넣지 않는다. " +
                "새 판 전체를 <instruction>과 </instruction> 사이에만 쓴다."
    }
}
