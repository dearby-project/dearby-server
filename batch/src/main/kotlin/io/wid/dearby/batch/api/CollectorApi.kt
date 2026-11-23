package io.wid.dearby.batch.api

import io.wid.dearby.batch.CollectorProperties
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

// API 서버의 배치 API(docs/api/collection.md "배치 API")를 서비스 토큰(X-Collector-Token)으로 부른다. 배치는 DB에 쓰지 않고 이것으로만 올린다.
// 본문은 JsonNode로 주고받는다(서버가 칸 규칙을 확인하고, 배치는 Claude가 낸 값을 그대로 넘긴다)
@Component
@Suppress("TooManyFunctions") // 배치 API 하나마다 하나다
class CollectorApi(private val properties: CollectorProperties, private val json: JsonMapper) {

    private val client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(TIMEOUT).build()

    // 돌 시리즈. manualOnly면 운영자가 요청한 것만(짧은 확인)
    fun due(manualOnly: Boolean = false): List<DueProgram> = get(
        "/v1/collector/due" + if (manualOnly) "?manualOnly=true" else "",
    ).body!!.values().map {
        DueProgram(
            it.path("programId").asString(),
            it.path("name").asString(""),
            it.path("trigger").asString("SCHEDULE"),
        )
    }

    fun context(programId: String): JsonNode = get(
        "/v1/collector/programs/$programId/context?feedbackLimit=${properties.feedbackLimit.coerceIn(
            1,
            MAX_FEEDBACK,
        )}",
    ).body!!

    // 실행 열기. 오늘 이미 돈 시리즈면 409 ALREADY_COLLECTED_TODAY(ApiException.code)
    fun startRun(body: Map<String, Any?>): JsonNode = post("/v1/collector/runs", body).body!!

    // 기수 하나 올리기. 거절(4xx)도 던지지 않고 그대로 돌려준다: 이유를 Claude에게 돌려주기 위해서다
    fun submit(runId: String, body: Any): ApiResponse = send("POST", "/v1/collector/runs/$runId/items", body)

    fun finishRun(runId: String, body: Map<String, Any?>): JsonNode =
        post("/v1/collector/runs/$runId/finish", body).body!!

    // 기다리는 방법 알아내기 하나를 가져간다. 없으면(204) null
    fun claimLearning(): JsonNode? = post("/v1/collector/learnings/claim", null).body

    fun learningResult(id: String, body: Map<String, Any?>): JsonNode =
        post("/v1/collector/learnings/$id/result", body).body!!

    // 기다리는 최적화 하나를 가져간다. 없으면(204) null
    fun claimOptimization(): JsonNode? = post("/v1/collector/optimizations/claim", null).body

    fun optimizationResult(id: String, body: Map<String, Any?>): JsonNode =
        post("/v1/collector/optimizations/$id/result", body).body!!

    // 찾을 조직 하나를 가져간다(운영자 요청이 먼저, auto면 자동 찾기 차례의 조직도). 없으면(204) null
    fun claimDiscovery(auto: Boolean): JsonNode? = post("/v1/collector/discoveries/claim?auto=$auto", null).body

    // 후보 하나 올리기. 거절(4xx)도 던지지 않고 돌려준다(이유를 Claude에게 돌려주기 위해서다)
    fun submitCandidate(discoveryId: String, body: Any): ApiResponse =
        send("POST", "/v1/collector/discoveries/$discoveryId/candidates", body)

    fun finishDiscovery(discoveryId: String, body: Map<String, Any?>): JsonNode =
        post("/v1/collector/discoveries/$discoveryId/finish", body).body!!

    private fun get(path: String) = send("GET", path, null).orThrow()

    private fun post(path: String, body: Any?) = send("POST", path, body).orThrow()

    fun send(method: String, path: String, body: Any?): ApiResponse {
        val token = properties.token?.trim().orEmpty()
        val publisher = if (body == null) {
            HttpRequest.BodyPublishers.noBody()
        } else {
            HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))
        }
        val request = HttpRequest.newBuilder(URI.create(properties.apiUrl.trimEnd('/') + path))
            .timeout(TIMEOUT)
            .header(TOKEN_HEADER, token)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .method(method, publisher)
            .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        val text = response.body().orEmpty()
        val node = if (text.isBlank()) null else runCatching { json.readTree(text) }.getOrNull()
        return ApiResponse(response.statusCode(), node)
    }

    data class DueProgram(val programId: String, val name: String, val trigger: String)

    data class ApiResponse(val status: Int, val body: JsonNode?) {
        val ok: Boolean get() = status in 200..299

        // ProblemDetail의 detail(사용자에게 보여도 되는 문장)과 code
        val detail: String get() = body?.path("detail")?.asString("")?.ifEmpty { null } ?: "HTTP $status"
        val code: String? get() = body?.path("code")?.asString("")?.ifEmpty { null }

        fun orThrow(): ApiResponse = if (ok) this else throw ApiException(status, detail, code)
    }

    class ApiException(val status: Int, detail: String, val code: String?) :
        RuntimeException("API $status${code?.let { " $it" } ?: ""}: $detail")

    private companion object {
        const val TOKEN_HEADER = "X-Collector-Token"
        const val MAX_FEEDBACK = 30
        val TIMEOUT: Duration = Duration.ofSeconds(30)
    }
}
