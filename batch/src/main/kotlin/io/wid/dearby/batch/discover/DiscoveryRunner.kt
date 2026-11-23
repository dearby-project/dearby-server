package io.wid.dearby.batch.discover

import io.wid.dearby.batch.CollectorProperties
import io.wid.dearby.batch.agent.ActivityAgent
import io.wid.dearby.batch.agent.AgentAuthException
import io.wid.dearby.batch.agent.AgentRun
import io.wid.dearby.batch.agent.AgentToolbox
import io.wid.dearby.batch.agent.DiscoveryToolbox
import io.wid.dearby.batch.api.CollectorApi
import io.wid.dearby.batch.fetch.BrowserRenderer
import io.wid.dearby.batch.fetch.PageFetcher
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode

// 수집 대상 찾기 한 번(docs/api/collection.md "수집 대상 찾기"): 가져간(claim) 조직 하나를 Claude가 "조직 이름 + 키워드"로 검색하고
// 공식 사이트를 받아 확인한 시리즈 후보를 submit_candidate로 낸다. 제출 한 번 = 업로드 API 한 번이고 서버의 결과(새 후보 · 이미 있는 시리즈 ·
// 이미 올라온 후보 · 버린 후보)나 거절 이유를 그대로 Claude에게 돌려준다. 어떤 실패든 FAILED와 이유로 닫는다(서버가 "없음"과 가른다)
@Component
class DiscoveryRunner(
    private val api: CollectorApi,
    private val agent: ActivityAgent,
    private val fetcher: PageFetcher,
    private val renderer: BrowserRenderer,
    private val properties: CollectorProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Suppress("TooGenericExceptionCaught")
    fun run(task: JsonNode) {
        val id = task.path("discoveryId").asString()
        val name = task.path("organization").path("name").asString("")
        val pages = AgentToolbox(
            fetcher,
            { _, _ -> AgentToolbox.Result("이 실행에서는 submit_activity를 쓰지 않는다", true) },
            properties.discoverMaxPages,
            renderer.takeIf { it.problem() == null },
        )
        lateinit var toolbox: DiscoveryToolbox
        toolbox =
            DiscoveryToolbox(pages) { input, evidence, verified -> upload(id, input, evidence, verified, toolbox) }
        val started = System.currentTimeMillis()
        val request = request(task)
        log.debug("{} 찾기 요청:\n{}", name, request)
        val outcome = try {
            runCatching { agent.discover(SYSTEM, request, toolbox) }
        } finally {
            renderer.close()
        }
        val error = outcome.exceptionOrNull()
        val finished = api.finishDiscovery(
            id,
            mapOf(
                "status" to if (error == null) "SUCCEEDED" else "FAILED",
                "rejectedCount" to toolbox.rejected,
                "error" to error?.let { "${it.javaClass.simpleName}: ${it.message.orEmpty()}".take(ERROR_CHARS) },
                "model" to agent.discoverModel,
                "stats" to stats(pages, toolbox, outcome.getOrNull(), started),
            ),
        )
        log.info(
            "{}: 찾기 {} · 새 후보 {} · 이미 있는 시리즈 {} · 이미 올라온 후보 {} · 거절 {} · 페이지 {}",
            name,
            finished.path("status").asString(""),
            finished.path("candidateCount").asInt(0),
            finished.path("linkedCount").asInt(0),
            finished.path("knownCount").asInt(0),
            toolbox.rejected,
            pages.pages,
        )
        if (error is AgentAuthException) throw error
        if (error != null) log.warn("{}: 찾기 실패", name, error)
    }

    // 후보 하나를 올린다. 받으면 서버의 판정을, 거절(4xx)이면 이유를 Claude에게 돌려준다. 토큰이 틀리면(401) 실행을 멈춘다
    private fun upload(
        id: String,
        input: JsonNode,
        evidence: List<Map<String, Any?>>,
        verified: Boolean,
        toolbox: DiscoveryToolbox,
    ): AgentToolbox.Result {
        val body = mapOf(
            "name" to text(input, "name"),
            "kind" to text(input, "kind"),
            "websiteUrl" to text(input, "websiteUrl"),
            "description" to text(input, "description"),
            "recurring" to input.path("recurring").takeIf { it.isBoolean }?.asBoolean(),
            "evidence" to evidence,
            "evidenceVerified" to verified,
            "existingProgramId" to text(input, "existingProgramId"),
        )
        val response = api.submitCandidate(id, body)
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
        val outcome = result.path("outcome").asString("")
        toolbox.count(outcome)
        val program = text(result, "programName")
        val text = when (outcome) {
            "NEW" -> "받음: 새 후보(운영자 확인 대기)"
            "LINKED" -> "받음: 이미 있는 시리즈 '${program.orEmpty()}'에 이어 기록함"
            "KNOWN" -> "받음: 이미 올라온 후보와 같아 이어 기록함"
            "DISMISSED" -> "받지 않음: 운영자가 버린 후보와 같다. 다시 내지 않는다"
            else -> "받음: $outcome"
        }
        return AgentToolbox.Result(text, false)
    }

    // 찾기 요청(사용자 메시지). 첫 줄 "조직: <이름>"은 FixtureAgent가 규칙을 고를 때도 쓴다
    fun request(task: JsonNode): String = buildString {
        val org = task.path("organization")
        append("조직: ${org.path("name").asString("")}\n")
        text(org, "kind")?.let { append("조직 종류: ${ORG_KINDS[it] ?: it}\n") }
        text(org, "homepageDomain")?.let { append("조직 홈페이지: https://$it\n") }
        text(org, "parentName")?.let { append("상위 조직: $it\n") }
        val children = org.path("childNames").values().map { it.asString() }
        if (children.isNotEmpty()) append("하위 조직: ${children.joinToString(", ")}\n")
        append("키워드: ${task.path("keywords").values().joinToString(", ") { it.asString() }}\n")
        if (text(org, "kind") == GOVERNMENT) append(governmentSearch(org.path("name").asString("")))
        append(
            "한도: 검색 ${properties.discoverMaxSearches}번, 페이지 ${properties.discoverMaxPages}쪽, " +
                "차례 ${properties.discoverMaxTurns}번\n",
        )
        val known = task.path("knownPrograms").values().toList()
        if (known.isNotEmpty()) {
            append(
                "\n## 이미 있는 시리즈(이 조직 · 상위 · 하위 조직의 시리즈와 숨긴 시리즈. 찾으면, 이름이 조금 달라도 같은 시리즈면 " +
                    "existingProgramId에 그 id를 넣어 다시 제출: 서버가 이어 기록)\n",
            )
            known.forEach { append(knownLine(it, org.path("id").asString(""))) }
        }
        val candidates = task.path("candidates").values().toList()
        val open = candidates.filter { it.path("status").asString("") != "DISMISSED" }
        if (open.isNotEmpty()) {
            append("\n## 이미 올라온 후보(찾으면 그대로 다시 제출)\n")
            open.forEach { append("- ${it.path("name").asString("")}${site(it)}\n") }
        }
        val dismissed = candidates.filter { it.path("status").asString("") == "DISMISSED" }
        if (dismissed.isNotEmpty()) {
            append("\n## 버린 후보(운영자가 수집 대상이 아니라고 함, 내지 않는다)\n")
            dismissed.forEach { append("- ${it.path("name").asString("")}${site(it)}\n") }
        }
    }

    // 정부기관 · 공공기관 조직: 산하 · 위탁 기관이 운영하는 인재 양성 사업을 찾는 검색을 한 번 더 하게 한다(계약 "주최와 운영이 다른 시리즈").
    // 그런 시리즈(예: 과학기술정보통신부의 SW 마에스트로)는 공식 사이트에 운영 기관만 적혀 있어 "조직 이름 + 키워드"로는 잘 나오지 않는다
    private fun governmentSearch(name: String) = "추가 검색(정부기관 · 공공기관): 산하 · 위탁 기관이 운영하는 인재 양성 사업을 찾는 검색을 한두 번 더 한다. " +
        "예: \"$name 주최 인재 양성 사업\", \"$name 지원 SW 교육 연수생 모집\". " +
        "찾은 사업은 이 조직이 주최(주무 부처)임을 보도 자료 · 사업 공고 · 공식 사이트의 다른 페이지에서 확인해 낸다\n"

    private fun site(node: JsonNode) = text(node, "websiteUrl")?.let { " $it" }.orEmpty()

    // "- SSAFY (BOOTCAMP) https://… [id …] · 조직: 삼성 · 숨김 · 기수: SSAFY 14기, SSAFY 13기"(그 조직의 시리즈면 조직을 적지 않는다)
    private fun knownLine(node: JsonNode, organizationId: String): String = buildString {
        append("- ${node.path("name").asString("")} (${node.path("kind").asString("")})${site(node)}")
        append(" [id ${node.path("id").asString("")}]")
        if (node.path("organizationId").asString("") != organizationId) {
            text(node, "organizationName")?.let { append(" · 조직: $it") }
        }
        if (node.path("hidden").asBoolean(false)) append(" · 숨김")
        val rounds = node.path("roundNames").values().map { it.asString() }
        if (rounds.isNotEmpty()) append(" · 기수: ${rounds.joinToString(", ")}")
        append("\n")
    }

    private fun stats(pages: AgentToolbox, toolbox: DiscoveryToolbox, run: AgentRun?, started: Long) =
        buildMap<String, Any?> {
            put("durationMs", System.currentTimeMillis() - started)
            put("pages", pages.pages)
            put("renderedPages", pages.rendered)
            put("submitted", toolbox.submitted)
            put("outcomes", toolbox.outcomes)
            put("evidence", toolbox.evidenceStats())
            put("stopReason", pages.finished?.let { "finish: $it" } ?: "finish 없이 끝남")
            put("calls", pages.calls.map { mapOf("name" to it.name, "url" to it.url, "result" to it.result) })
            run?.let {
                put("turns", it.turns)
                put("costUsd", it.costUsd)
                put("maxTurnsHit", it.maxTurnsHit)
                put("usage", it.usage)
                if (it.maxTurnsHit) put("stopReason", "차례 한도(${properties.discoverMaxTurns})")
            }
        }

    private fun text(node: JsonNode, key: String): String? =
        node.path(key).takeIf { it.isString }?.asString()?.trim()?.ifEmpty { null }

    private companion object {
        const val UNAUTHORIZED = 401
        const val GOVERNMENT = "GOVERNMENT"
        const val ERROR_CHARS = 1000
        val ORG_KINDS = mapOf("SCHOOL" to "학교", "COMPANY" to "회사", "GOVERNMENT" to "정부기관", "CLUB" to "연합동아리")

        // 시스템 프롬프트(batch/src/main/resources/prompts/discover-system.md)
        val SYSTEM: String = DiscoveryRunner::class.java.getResource("/prompts/discover-system.md")!!.readText().trim()
    }
}
