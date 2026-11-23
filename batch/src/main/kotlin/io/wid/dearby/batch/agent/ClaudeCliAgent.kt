package io.wid.dearby.batch.agent

import io.wid.dearby.batch.CollectorProperties
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

// Claude Code CLI를 비대화형(-p) 하위 프로세스로 돌린다(1세대 ClaudeCli · ClaudeCliActivityAgent).
// 인증은 구독뿐이다: CLAUDE_CODE_OAUTH_TOKEN(claude setup-token), macOS에서는 키체인의 로그인도 된다. API 키(ANTHROPIC_API_KEY)는 쓰지 않는다:
// 환경에 있어도 하위 프로세스에 넘기지 않아 API 요금으로 돌지 않는다(2026-11-23).
// 기본 시스템 프롬프트 · 사용자 설정 · 이번 실행 밖의 MCP · 세션 저장을 쓰지 않고, 빈 임시 폴더에서 돌아 CLAUDE.md를 읽지 않는다.
// 하위 프로세스에는 실행에 필요한 환경 변수만 넘긴다(서비스 토큰은 넘기지 않는다)
@Component
@ConditionalOnProperty(name = ["dearby.collection.agent"], havingValue = "claude", matchIfMissing = true)
class ClaudeCliAgent(private val properties: CollectorProperties, private val json: JsonMapper) : ActivityAgent {

    override val model: String get() = properties.model

    override val learnModel: String get() = properties.optimizerModel

    override val discoverModel: String get() = properties.discoverModel.ifBlank { properties.model }

    // 준비 확인(claude --version) 결과를 잠시 기억한다(짧은 확인 주기마다 하위 프로세스를 띄우지 않게)
    @Volatile private var setupChecked: Pair<Long, String?>? = null

    // 마지막 인증 실패(시각 · 이유). AUTH_COOLDOWN 동안은 준비 안 됨으로 보고 실행을 열지 않는다(확인마다 FAILED 실행이 쌓이지 않게)
    @Volatile private var authFailure: Pair<Long, String>? = null

    override fun problem(): String? = authProblem() ?: cachedSetupProblem()

    private fun cachedSetupProblem(): String? {
        val now = System.currentTimeMillis()
        setupChecked?.let { (at, problem) -> if (now - at < SETUP_CACHE_MS) return problem }
        return setupProblem().also { setupChecked = now to it }
    }

    private fun authProblem(): String? {
        val (at, reason) = authFailure ?: return null
        if (System.currentTimeMillis() - at < AUTH_COOLDOWN_MS) {
            return "Claude 인증 실패(${AUTH_COOLDOWN_MS / MINUTE_MS}분 뒤 다시 봄): $reason"
        }
        authFailure = null
        return null
    }

    private fun setupProblem(): String? {
        val mac = System.getProperty("os.name").startsWith("Mac")
        if (!mac && System.getenv(AUTH_ENV).isNullOrBlank()) {
            return "Claude 인증이 없음(CLAUDE_CODE_OAUTH_TOKEN: claude setup-token으로 만든 구독 토큰)"
        }
        return try {
            val process = ProcessBuilder(properties.cliPath, "--version").redirectErrorStream(true).start()
            if (process.waitFor(VERSION_TIMEOUT_SECONDS, TimeUnit.SECONDS) && process.exitValue() == 0) {
                null
            } else {
                "claude --version 실패"
            }
        } catch (e: java.io.IOException) {
            "claude CLI가 없음: ${e.message}"
        }
    }

    override fun collect(systemPrompt: String, request: String, toolbox: AgentToolbox): AgentRun = withTools(
        Limits(properties.model, properties.maxTurns, properties.maxBudgetUsd.toPlainString(), properties.cliTimeout),
        systemPrompt,
        request,
        toolbox,
    )

    override fun discover(systemPrompt: String, request: String, toolbox: DiscoveryToolbox): AgentRun = withTools(
        Limits(
            discoverModel,
            properties.discoverMaxTurns,
            properties.discoverMaxBudgetUsd.toPlainString(),
            properties.discoverTimeout,
        ),
        systemPrompt,
        request,
        toolbox,
    )

    private data class Limits(val model: String, val maxTurns: Int, val budget: String, val timeout: java.time.Duration)

    // 도구(MCP 서버 + 내장 WebSearch)를 쓰는 실행 한 번
    private fun withTools(limits: Limits, systemPrompt: String, request: String, toolbox: McpTools): AgentRun {
        val result = McpToolServer(toolbox, json).use { server ->
            withWorkDir { workDir ->
                val system = Files.writeString(workDir.resolve("SYSTEM.md"), systemPrompt)
                val command = toolCommand(limits, system, mcpConfig(workDir, server.url), toolbox.allowedToolNames)
                execute(command, request, workDir, limits.timeout)
            }
        }
        val subtype = result.path("subtype").asString("")
        val maxTurns = subtype == "error_max_turns"
        if (result.path("is_error").asBoolean(false) && !maxTurns) {
            val text = result.path("result").asString("")
            requireAuthenticated(text)
            error("claude CLI 실패: $subtype ${text.take(ERROR_CHARS)}")
        }
        return AgentRun(
            turns = result.path("num_turns").asInt(0),
            costUsd = cost(result),
            maxTurnsHit = maxTurns,
            usage = usage(result.path("usage")),
        )
    }

    override fun revise(systemPrompt: String, prompt: String): AgentReply = ask(systemPrompt, prompt, null)

    override fun learn(systemPrompt: String, prompt: String): AgentReply =
        ask(systemPrompt, prompt, properties.learnMaxBudgetUsd.toPlainString())

    // 도구 없이 한 차례 묻는다(optimizerModel). budget이 있으면 --max-budget-usd
    private fun ask(systemPrompt: String, prompt: String, budget: String?): AgentReply {
        val result = withWorkDir { workDir ->
            val command = listOf(
                properties.cliPath, "-p",
                "--model", properties.optimizerModel,
                "--output-format", "json",
                "--system-prompt", systemPrompt,
                "--max-turns", "1",
                "--tools", "",
                "--strict-mcp-config",
                "--setting-sources", "",
                "--no-session-persistence",
            ) + (budget?.let { listOf("--max-budget-usd", it) } ?: emptyList())
            execute(command, prompt, workDir, properties.cliTimeout)
        }
        if (result.path("is_error").asBoolean(false)) {
            val text = result.path("result").asString("")
            requireAuthenticated(text)
            error("claude CLI 실패: ${result.path("subtype").asString("")} ${text.take(ERROR_CHARS)}")
        }
        return AgentReply(result.path("result").asString(""), cost(result), usage(result.path("usage")))
    }

    private fun toolCommand(limits: Limits, systemPrompt: Path, mcpConfig: Path, agentTools: List<String>) = listOf(
        properties.cliPath, "-p",
        "--model", limits.model,
        "--output-format", "json",
        "--system-prompt-file", systemPrompt.toString(),
        "--max-turns", limits.maxTurns.toString(),
        "--max-budget-usd", limits.budget,
        "--mcp-config", mcpConfig.toString(),
        "--strict-mcp-config",
        // 내장 도구는 웹 검색만(시작 주소가 없거나 모자랄 때 공식 공지 찾기, 수집 대상 찾기의 키워드 검색). WebFetch · Bash 등은 없다
        "--tools", BUILT_IN_TOOLS.joinToString(","),
        "--allowedTools", (BUILT_IN_TOOLS + agentTools).joinToString(","),
        "--setting-sources", "",
        "--no-session-persistence",
    )

    private fun <T> withWorkDir(block: (Path) -> T): T {
        val workDir = Files.createTempDirectory("dearby-claude-")
        try {
            return block(workDir)
        } finally {
            workDir.toFile().deleteRecursively()
        }
    }

    // 요청은 표준 입력으로 넘긴다(명령 인자 길이 제한). 출력은 파일로 받는다(파이프를 읽으며 기다리면 CLI가 멈췄을 때 시간 제한이 걸리지 않는다)
    private fun execute(command: List<String>, prompt: String, workDir: Path, timeout: java.time.Duration): JsonNode {
        val stdout = workDir.resolve("stdout.json").toFile()
        val stderr = workDir.resolve("stderr.txt").toFile()
        val builder = ProcessBuilder(command).directory(workDir.toFile()).redirectOutput(stdout).redirectError(stderr)
        builder.environment().keys.retainAll(PASSED_ENV)
        // 도구 결과(페이지 본문 4만 자)가 MCP 결과 한도(기본 25,000토큰)에 잘리지 않게 한다
        builder.environment()["MAX_MCP_OUTPUT_TOKENS"] = MAX_MCP_OUTPUT_TOKENS
        val process = builder.start()
        process.outputStream.bufferedWriter().use { it.write(prompt) }
        if (!process.waitFor(timeout.toSeconds(), TimeUnit.SECONDS)) {
            process.destroyForcibly()
            error("claude CLI가 $timeout 안에 끝나지 않음")
        }
        return runCatching { json.readTree(stdout.readText()) }.getOrNull()
            ?: error("claude CLI 종료 ${process.exitValue()}: ${stderr.readText().take(ERROR_CHARS)}")
    }

    // 도구 서버 주소(비밀 경로 포함)는 명령 인자에 두지 않고(ps에 보인다) 소유자만 읽는 파일로 넘긴다. 폴더째 실행 뒤 지운다
    private fun mcpConfig(workDir: Path, mcpUrl: String): Path {
        val file = Files.createFile(
            workDir.resolve("mcp.json"),
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")),
        )
        val config = mapOf("mcpServers" to mapOf(AgentToolbox.SERVER to mapOf("type" to "http", "url" to mcpUrl)))
        Files.writeString(file, json.writeValueAsString(config))
        return file
    }

    // 인증 실패 글(2026-11-23 실제 실행: "Not logged in · Please run /login")이면 기억하고 AgentAuthException
    private fun requireAuthenticated(text: String) {
        if (AUTH_FAILURES.none { text.contains(it, ignoreCase = true) }) return
        val reason = text.lineSequence().first().take(ERROR_CHARS)
        authFailure = System.currentTimeMillis() to reason
        throw AgentAuthException("Claude 인증 실패: $reason")
    }

    private fun cost(result: JsonNode) = result.path("total_cost_usd").takeIf { it.isNumber }?.asDouble()

    private fun usage(usage: JsonNode) = mapOf(
        "inputTokens" to usage.path("input_tokens").asLong(0),
        "outputTokens" to usage.path("output_tokens").asLong(0),
        "cacheCreationInputTokens" to usage.path("cache_creation_input_tokens").asLong(0),
        "cacheReadInputTokens" to usage.path("cache_read_input_tokens").asLong(0),
        "webSearchRequests" to usage.path("server_tool_use").path("web_search_requests").asLong(0),
    )

    private companion object {
        const val MAX_MCP_OUTPUT_TOKENS = "40000"
        const val VERSION_TIMEOUT_SECONDS = 30L
        const val ERROR_CHARS = 500
        const val AUTH_ENV = "CLAUDE_CODE_OAUTH_TOKEN"
        const val MINUTE_MS = 60_000L
        const val AUTH_COOLDOWN_MS = 60 * MINUTE_MS
        const val SETUP_CACHE_MS = 5 * MINUTE_MS
        val AUTH_FAILURES = listOf(
            "Not logged in",
            "/login",
            "Invalid API key",
            "authentication_error",
            "OAuth token has expired",
            "invalid x-api-key",
            "Invalid bearer token",
        )
        val BUILT_IN_TOOLS = listOf("WebSearch")
        val PASSED_ENV = setOf("HOME", "PATH", "LANG", "LC_ALL", "TMPDIR", "USER") + AUTH_ENV
    }
}
