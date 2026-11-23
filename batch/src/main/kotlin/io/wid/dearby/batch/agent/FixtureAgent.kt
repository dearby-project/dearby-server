package io.wid.dearby.batch.agent

import io.wid.dearby.batch.CollectorProperties
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

// 로컬 확인용 에이전트(COLLECTION_AGENT=fixture). Claude를 부르지 않고, 고정 결과 파일(COLLECTION_FIXTURE_PATH)의 제출을
// 이번 실행의 MCP 도구 서버에 Claude처럼 tools/call로 보낸다. 그래서 도구 서버 · 업로드 API · 거절 이유 돌려주기까지 운영과 같은 길을 지난다.
//
// 파일 모양: {"rules": [{"program": "시리즈 이름", "whenContains": "지침에 이 글이 있으면" | null, "fetch": [받을 https 주소…],
//                       "submissions": [submit_activity 입력…]}],
//            "revision": "지침 수정안에 덧붙일 줄",
//            "learning": {"칸 이름": {"found": true, "method": "…", "quote": "원문 구절", "pageUrl": "https://…", "whyWrong": "…"}
//                         | {"found": false, "reason": "…"}},
//            "discovery": [{"organization": "조직 이름", "fetch": [받을 https 주소…], "candidates": [submit_candidate 입력…],
//                           "fail": "이 글로 실패(없으면 성공)"}]}
// 수집 대상 찾기는 요청의 "조직: <이름>" 줄과 organization이 같은 규칙을 쓴다. 규칙이 없으면 아무것도 내지 않고 끝난다(찾아 봤지만 없음).
// 요청에 program이 들어 있는 규칙 가운데 whenContains가 지침 · 요청에 있는 것을 먼저, 없으면 whenContains가 없는 것을 쓴다.
// fetch의 주소는 제출 전에 fetch_page로 받는다(근거 구절 대조 · 렌더링 확인용, 실제로 받으므로 인터넷이 필요하다).
// 제출이 "올리지 않음"(근거 구절을 확인하지 못함)으로 돌아오면 Claude처럼 같은 입력을 한 번 다시 낸다(근거 미확인으로 올라간다)
@Component
@ConditionalOnProperty(name = ["dearby.collection.agent"], havingValue = "fixture")
class FixtureAgent(private val properties: CollectorProperties, private val json: JsonMapper) : ActivityAgent {

    private val client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
    private val ids = AtomicInteger()

    override val model: String get() = "fixture"

    override val learnModel: String get() = "fixture"

    override val discoverModel: String get() = "fixture"

    override fun problem(): String? {
        val path = fixturePath() ?: return "고정 결과 파일이 없음(COLLECTION_FIXTURE_PATH)"
        return if (Files.isRegularFile(path)) null else "고정 결과 파일을 찾을 수 없음: $path"
    }

    override fun collect(systemPrompt: String, request: String, toolbox: AgentToolbox): AgentRun {
        val fixture = json.readTree(Files.readString(fixturePath()!!))
        val text = systemPrompt + "\n" + request
        val rules = fixture.path("rules").values().filter { request.contains(it.path("program").asString("\u0000")) }
        val rule =
            rules.firstOrNull { rule ->
                rule.path("whenContains").asString("").let {
                    it.isNotEmpty() &&
                        text.contains(it)
                }
            }
                ?: rules.firstOrNull { it.path("whenContains").asString("").isEmpty() }
        var turns = 0
        McpToolServer(toolbox, json).use { server ->
            rpc(server.url, "initialize", mapOf("protocolVersion" to "2025-06-18"))
            rpc(server.url, "tools/list", emptyMap<String, Any>())
            rule?.path("fetch")?.values()?.forEach {
                turns++
                rpc(
                    server.url,
                    "tools/call",
                    mapOf(
                        "name" to AgentToolbox.FETCH,
                        "arguments" to mapOf("url" to it.asString()),
                    ),
                )
            }
            rule?.path("submissions")?.values()?.forEach {
                turns++
                val call = mapOf("name" to AgentToolbox.SUBMIT, "arguments" to it)
                val result = rpc(server.url, "tools/call", call).path("result")
                val text = result.path("content").path(0).path("text").asString("")
                if (result.path("isError").asBoolean(false) && text.startsWith("올리지 않음")) {
                    turns++
                    rpc(server.url, "tools/call", call)
                }
            }
            rpc(
                server.url,
                "tools/call",
                mapOf(
                    "name" to AgentToolbox.FINISH,
                    "arguments" to mapOf("reason" to "고정 결과를 모두 제출함"),
                ),
            )
        }
        return AgentRun(turns = turns + 1, costUsd = 0.0, maxTurnsHit = false, usage = emptyMap())
    }

    // 지침 수정안: 요청의 지금 지침 뒤에 고정 결과의 revision 줄을 붙인 판
    override fun revise(systemPrompt: String, prompt: String): AgentReply {
        val fixture = json.readTree(Files.readString(fixturePath()!!))
        val current = prompt.substringAfter("<current_instruction>\n", "").substringBefore("\n</current_instruction>")
        val revision = fixture.path("revision").asString("")
        return AgentReply("<instruction>\n$current\n$revision\n</instruction>", 0.0)
    }

    // 방법 알아내기: 요청에 든 칸(<field name="…">)마다 고정 결과 파일의 learning[칸]을 그대로 낸다(없는 칸은 내지 않는다)
    override fun learn(systemPrompt: String, prompt: String): AgentReply {
        val fixture = json.readTree(Files.readString(fixturePath()!!))
        val fields = FIELD.findAll(prompt).map { it.groupValues[1] }.toList()
        val results = fields.mapNotNull { field ->
            fixture.path("learning").path(field).takeIf { it.isObject }?.let { json.convertValue(it, Map::class.java) }
                ?.let { mapOf("field" to field) + it.mapKeys { (key, _) -> key.toString() } }
        }
        return AgentReply("<result>${json.writeValueAsString(mapOf("fields" to results))}</result>", 0.0)
    }

    // 수집 대상 찾기: 조직 이름이 같은 규칙의 fetch를 받고 candidates를 차례로 낸다(올리지 않음이면 한 번 다시). fail이 있으면 받은 뒤 실패로 끝난다
    override fun discover(systemPrompt: String, request: String, toolbox: DiscoveryToolbox): AgentRun {
        val fixture = json.readTree(Files.readString(fixturePath()!!))
        val organization = ORGANIZATION.find(request)?.groupValues?.get(1)?.trim()
        val rule = fixture.path("discovery").values().firstOrNull {
            it.path("organization").asString("") == organization
        }
        var turns = 0
        McpToolServer(toolbox, json).use { server ->
            rpc(server.url, "initialize", mapOf("protocolVersion" to "2025-06-18"))
            rpc(server.url, "tools/list", emptyMap<String, Any>())
            rule?.path("fetch")?.values()?.forEach {
                turns++
                rpc(
                    server.url,
                    "tools/call",
                    mapOf(
                        "name" to AgentToolbox.FETCH,
                        "arguments" to mapOf("url" to it.asString()),
                    ),
                )
            }
            rule?.path("fail")?.takeIf { it.isString }?.let { error(it.asString()) }
            rule?.path("candidates")?.values()?.forEach {
                turns++
                val call = mapOf("name" to DiscoveryToolbox.SUBMIT, "arguments" to it)
                val result = rpc(server.url, "tools/call", call).path("result")
                val text = result.path("content").path(0).path("text").asString("")
                if (result.path("isError").asBoolean(false) && text.startsWith("올리지 않음")) {
                    turns++
                    rpc(server.url, "tools/call", call)
                }
            }
            rpc(
                server.url,
                "tools/call",
                mapOf("name" to AgentToolbox.FINISH, "arguments" to mapOf("reason" to "고정 결과를 모두 제출함")),
            )
        }
        return AgentRun(turns = turns + 1, costUsd = 0.0, maxTurnsHit = false, usage = emptyMap())
    }

    private fun fixturePath(): Path? = properties.fixturePath?.trim()?.ifEmpty { null }?.let(Path::of)

    private companion object {
        val FIELD = Regex("<field name=\"([A-Za-z]+)\">")
        val ORGANIZATION = Regex("(?m)^조직: (.+)$")
    }

    private fun rpc(url: String, method: String, params: Any): JsonNode {
        val body = mapOf("jsonrpc" to "2.0", "id" to ids.incrementAndGet(), "method" to method, "params" to params)
        val request = HttpRequest.newBuilder(URI.create(url))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)))
            .build()
        return json.readTree(client.send(request, HttpResponse.BodyHandlers.ofString()).body())
    }
}
