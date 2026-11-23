package io.wid.dearby.batch.fetch

import io.wid.dearby.batch.CollectorProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

// 브라우저 렌더링(docs/api/collection.md "브라우저 렌더링"): 본문이 거의 빈 페이지를 헤드리스 Chromium(chrome-headless-shell)으로 실행해
// 그려진 글(document.body.innerText)과 링크를 얻는다. 기본은 꺼져 있고(COLLECTION_RENDER_ENABLED), 브라우저는 이미지에 빌드 인자로만 들어간다.
// Playwright 라이브러리 대신 DevTools 프로토콜(CDP)을 직접 쓴다: jar에 플랫폼별 드라이버(수백 MB)가 실리지 않고, 요청을 Fetch 도메인으로
// 모두 가로채 PageFetcher.exchange(https만 · 사설 · 내부 주소 금지 · 리다이렉트마다 검사)로 대신 보낸 뒤 응답을 넣어 준다.
// 브라우저 자신은 네트워크에 닿지 않는다: 닿지 않는 프록시(127.0.0.1:9)를 쓰게 띄워, 가로채지 못한 요청(웹소켓 등)은 실패한다.
// 브라우저는 처음 쓸 때 띄우고 시리즈 하나의 수집이 끝나면(close) 내린다
@Component
class BrowserRenderer(
    private val properties: CollectorProperties,
    private val fetcher: PageFetcher,
    private val json: JsonMapper,
) : AutoCloseable {

    private val log = LoggerFactory.getLogger(javaClass)
    private var browser: Browser? = null

    @Volatile private var checked: String? = null

    // 렌더링을 쓸 수 없는 까닭(꺼짐 · 브라우저 없음). 쓸 수 있으면 null. 브라우저 확인은 한 번만 한다
    fun problem(): String? {
        if (!properties.renderEnabled) return "꺼져 있음(COLLECTION_RENDER_ENABLED)"
        checked?.let { return it.ifEmpty { null } }
        val found = try {
            val process = ProcessBuilder(properties.browserPath, "--version").redirectErrorStream(true).start()
            if (process.waitFor(VERSION_TIMEOUT_SECONDS, TimeUnit.SECONDS) && process.exitValue() == 0) {
                null
            } else {
                "${properties.browserPath} --version 실패"
            }
        } catch (e: java.io.IOException) {
            "브라우저가 없음(${properties.browserPath}, 이미지는 INSTALL_BROWSER=true로 빌드): ${e.message}"
        }
        checked = found.orEmpty()
        return found
    }

    /**
     * 페이지를 그려 글과 링크를 얻는다. 첫 주소부터 모든 요청이 PageFetcher의 검사를 지난다.
     * @throws PageFetcher.FetchException 그리지 못했을 때(이유: "렌더링 실패: …")
     */
    @Synchronized
    @Throws(PageFetcher.FetchException::class)
    @Suppress("SwallowedException") // 까닭은 글로 옮긴다(도구 결과로 Claude에게 간다)
    fun render(url: String): PageFetcher.Page {
        fetcher.guard(runCatching { URI(url) }.getOrElse { throw failure("주소가 올바르지 않음") })
        val current = try {
            browser ?: Browser.launch(properties.browserPath, json).also {
                browser = it
                log.info("헤드리스 브라우저를 띄움(렌더링)")
            }
        } catch (e: java.io.IOException) {
            throw failure("브라우저를 띄우지 못함(${e.message})")
        }
        return try {
            current.render(url, fetcher)
        } catch (e: PageFetcher.FetchException) {
            log.info("렌더링 실패 {}: {}", url, e.message)
            throw e
        } catch (e: TimeoutException) {
            close()
            throw logged(url, failure("${RENDER_TIMEOUT_SECONDS}초 안에 그리지 못함"))
        } catch (e: java.util.concurrent.ExecutionException) {
            close()
            throw logged(url, failure(e.cause?.message ?: e.message.orEmpty()))
        } catch (e: java.io.IOException) {
            close()
            throw logged(url, failure(e.message.orEmpty()))
        }
    }

    private fun logged(url: String, e: PageFetcher.FetchException) = e.also {
        log.info("렌더링 실패 {}: {}", url, it.message)
    }

    // 브라우저를 내린다(시리즈 하나의 수집이 끝날 때 부른다). 띄우지 않았으면 아무것도 하지 않는다
    @Synchronized
    override fun close() {
        browser?.close()
        browser = null
    }

    private class Browser(
        private val process: Process,
        private val socket: WebSocket,
        private val profile: Path,
        private val json: JsonMapper,
        private val listener: Listener,
    ) {
        private val workers: ExecutorService = Executors.newFixedThreadPool(WORKERS)

        fun render(url: String, fetcher: PageFetcher): PageFetcher.Page {
            val target = call("Target.createTarget", mapOf("url" to "about:blank")).path("targetId").asString()
            val session = call("Target.attachToTarget", mapOf("targetId" to target, "flatten" to true))
                .path("sessionId").asString()
            val page = PageState()
            listener.sessions[session] = { method, params -> event(session, page, method, params, fetcher) }
            try {
                call(
                    "Fetch.enable",
                    mapOf("patterns" to listOf(mapOf("urlPattern" to "*", "requestStage" to "Request"))),
                    session,
                )
                call("Page.enable", emptyMap<String, Any>(), session)
                val navigated = call("Page.navigate", mapOf("url" to url), session)
                navigated.path("errorText").asString("").takeIf { it.isNotEmpty() }?.let {
                    throw failure(page.blocked ?: it)
                }
                page.loaded.get(RENDER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                waitIdle(page)
                val result = call(
                    "Runtime.evaluate",
                    mapOf("expression" to READ_PAGE, "returnByValue" to true),
                    session,
                ).path("result").path("value").asString("{}")
                val read = json.readTree(result)
                val text = read.path("text").asString("")
                if (text.length > MAX_TEXT_CHARS) throw failure("${MAX_TEXT_CHARS / MILLION}백만 자 초과")
                val finalUrl = read.path("url").asString(url)
                fetcher.guard(URI(finalUrl))
                return PageFetcher.Page(
                    url = finalUrl,
                    text = text.replace(BLANK_LINES, "\n\n").trim(),
                    links = read.path("links").values().map {
                        it.asString("")
                    }.filter { it.startsWith("http") }.distinct(),
                    rendered = true,
                )
            } finally {
                listener.sessions.remove(session)
                runCatching { call("Target.closeTarget", mapOf("targetId" to target)) }
            }
        }

        // 네트워크가 잠잠해질 때까지(가로챈 요청이 IDLE_MS 동안 없을 때) 기다린다. 끝없이 부르는 페이지는 IDLE_LIMIT_MS까지 그려진 것을 쓴다
        private fun waitIdle(page: PageState) {
            val deadline = System.currentTimeMillis() + IDLE_LIMIT_MS
            while (System.currentTimeMillis() < deadline) {
                val quiet = page.inFlight.get() == 0 && System.currentTimeMillis() - page.lastActivity.get() >= IDLE_MS
                if (quiet) return
                Thread.sleep(POLL_MS)
            }
        }

        private fun event(session: String, page: PageState, method: String, params: JsonNode, fetcher: PageFetcher) {
            LOG.debug("CDP {} {}", method, params.path("request").path("url").asString(""))
            when (method) {
                "Page.loadEventFired" -> page.loaded.complete(Unit)

                "Fetch.requestPaused" -> {
                    page.inFlight.incrementAndGet()
                    page.lastActivity.set(System.currentTimeMillis())
                    workers.execute {
                        try {
                            intercept(session, page, params, fetcher)
                        } finally {
                            page.inFlight.decrementAndGet()
                            page.lastActivity.set(System.currentTimeMillis())
                        }
                    }
                }
            }
        }

        // 가로챈 요청 하나: 이미지 · 글꼴 · 미디어는 막고, 나머지는 검사를 지나 대신 받아 넣어 준다
        @Suppress("TooGenericExceptionCaught", "ReturnCount") // 요청 하나의 어떤 실패도 그 요청만 실패시킨다
        private fun intercept(session: String, page: PageState, params: JsonNode, fetcher: PageFetcher) {
            val requestId = params.path("requestId").asString()
            val request = params.path("request")
            val url = request.path("url").asString("")
            val document = params.path("resourceType").asString("") == "Document"
            fun fail(reason: String) {
                if (document) page.blocked = reason
                runCatching {
                    send(
                        "Fetch.failRequest",
                        mapOf(
                            "requestId" to requestId,
                            "errorReason" to "BlockedByClient",
                        ),
                        session,
                    )
                }
            }
            if (params.path("resourceType").asString("") in BLOCKED_TYPES) return fail("막은 자원")
            if (page.requests.incrementAndGet() > MAX_REQUESTS) return fail("요청이 ${MAX_REQUESTS}개를 넘음")
            try {
                val headers = request.path("headers").properties().associate { (name, value) ->
                    name to
                        value.asString("")
                }
                val body = request.path("postData").takeIf { it.isString }?.asString()?.toByteArray()
                val response = fetcher.exchange(
                    request.path("method").asString("GET"),
                    url,
                    headers,
                    body,
                    MAX_RESOURCE_BYTES,
                )
                if (page.bytes.addAndGet(response.body.size.toLong()) > MAX_TOTAL_BYTES) return fail("받은 양이 너무 큼")
                send(
                    "Fetch.fulfillRequest",
                    mapOf(
                        "requestId" to requestId,
                        "responseCode" to response.status,
                        // HTTP/2의 가짜 머리(:status)와 본문 · 길이 머리는 넘기지 않는다
                        "responseHeaders" to response.headers
                            .filterKeys { !it.startsWith(":") && it.lowercase() !in DROPPED_RESPONSE_HEADERS }
                            .flatMap { (name, values) -> values.map { mapOf("name" to name, "value" to it) } },
                        "body" to Base64.getEncoder().encodeToString(response.body),
                    ),
                    session,
                ).whenComplete { _, error -> if (error != null) fail("응답을 넣지 못함: ${error.message}") }
            } catch (e: PageFetcher.FetchException) {
                fail(e.message.orEmpty())
            } catch (e: Exception) {
                fail("${e.javaClass.simpleName}: ${e.message.orEmpty()}")
            }
        }

        fun call(method: String, params: Map<String, Any?>, session: String? = null): JsonNode =
            send(method, params, session).get(RENDER_TIMEOUT_SECONDS, TimeUnit.SECONDS)

        fun send(method: String, params: Map<String, Any?>, session: String? = null): CompletableFuture<JsonNode> {
            val id = listener.ids.incrementAndGet()
            val future = CompletableFuture<JsonNode>()
            listener.pending[id] = future
            val message = buildMap {
                put("id", id)
                put("method", method)
                put("params", params)
                session?.let { put("sessionId", it) }
            }
            synchronized(socket) { socket.sendText(json.writeValueAsString(message), true).join() }
            return future
        }

        fun close() {
            runCatching { socket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(1, TimeUnit.SECONDS) }
            workers.shutdownNow()
            process.descendants().forEach { it.destroyForcibly() }
            process.destroyForcibly()
            runCatching { process.waitFor(CLOSE_WAIT_SECONDS, TimeUnit.SECONDS) }
            profile.toFile().deleteRecursively()
        }

        companion object {
            // 빈 프로필 · 샌드박스 없음(컨테이너의 일반 사용자) · 닿지 않는 프록시(가로채지 못한 요청은 실패) · 디버깅 포트는 127.0.0.1 임의 포트
            @Suppress("SwallowedException", "TooGenericExceptionCaught") // 띄우기의 어떤 실패도 IOException 하나로 알린다
            fun launch(path: String, json: JsonMapper): Browser {
                val profile = Files.createTempDirectory("dearby-browser-")
                val process = ProcessBuilder(
                    path,
                    "--headless",
                    "--no-sandbox",
                    "--disable-gpu",
                    "--disable-dev-shm-usage",
                    "--disable-extensions",
                    "--disable-background-networking",
                    "--disable-component-update",
                    "--disable-sync",
                    "--no-first-run",
                    "--no-default-browser-check",
                    "--mute-audio",
                    "--proxy-server=http://127.0.0.1:9",
                    "--proxy-bypass-list=<-loopback>",
                    "--remote-debugging-address=127.0.0.1",
                    "--remote-debugging-port=0",
                    "--user-data-dir=$profile",
                    "about:blank",
                ).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
                val endpoint = CompletableFuture.supplyAsync {
                    process.errorStream.bufferedReader().lineSequence()
                        .firstNotNullOfOrNull { DEVTOOLS.find(it)?.groupValues?.get(1) }
                }
                val address = try {
                    endpoint.get(LAUNCH_TIMEOUT_SECONDS, TimeUnit.SECONDS) ?: error("디버깅 주소를 받지 못함")
                } catch (e: Exception) {
                    process.destroyForcibly()
                    profile.toFile().deleteRecursively()
                    throw java.io.IOException(e.message ?: e.javaClass.simpleName)
                }
                // 남은 오류 출력은 버린다(파이프가 차서 브라우저가 멈추지 않게)
                Thread.ofVirtual().start {
                    runCatching { process.errorStream.transferTo(java.io.OutputStream.nullOutputStream()) }
                }
                val listener = Listener(json)
                val socket = HttpClient.newHttpClient().newWebSocketBuilder()
                    .buildAsync(URI(address), listener)
                    .get(LAUNCH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                return Browser(process, socket, profile, json, listener)
            }
        }
    }

    private class PageState {
        val loaded = CompletableFuture<Unit>()
        val inFlight = AtomicInteger()
        val requests = AtomicInteger()
        val bytes = AtomicLong()
        val lastActivity = AtomicLong(System.currentTimeMillis())

        @Volatile var blocked: String? = null // 첫 문서를 막은 까닭
    }

    // 웹소켓 메시지: 응답(id)은 기다리는 호출에, 사건(method)은 세션의 처리기에. 조각난 메시지는 이어 붙인다
    private class Listener(private val json: JsonMapper) : WebSocket.Listener {
        val ids = AtomicInteger()
        val pending = ConcurrentHashMap<Int, CompletableFuture<JsonNode>>()
        val sessions = ConcurrentHashMap<String, (String, JsonNode) -> Unit>()
        private val buffer = StringBuilder()

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            buffer.append(data)
            if (last) {
                val message = runCatching { json.readTree(buffer.toString()) }.getOrNull()
                buffer.setLength(0)
                message?.let(::dispatch)
            }
            webSocket.request(1)
            return null
        }

        private fun dispatch(message: JsonNode) {
            if (message.has("id")) {
                val future = pending.remove(message.path("id").asInt()) ?: return
                if (message.has("error")) {
                    future.completeExceptionally(
                        java.io.IOException(message.path("error").path("message").asString("CDP 오류")),
                    )
                } else {
                    future.complete(message.path("result"))
                }
                return
            }
            val session = message.path("sessionId").asString("")
            sessions[session]?.invoke(message.path("method").asString(""), message.path("params"))
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String?): CompletionStage<*>? {
            pending.values.forEach { it.completeExceptionally(java.io.IOException("브라우저 연결이 끊김")) }
            return null
        }
    }

    private companion object {
        val LOG = LoggerFactory.getLogger(BrowserRenderer::class.java)

        fun failure(reason: String) = PageFetcher.FetchException("렌더링 실패: $reason")

        const val VERSION_TIMEOUT_SECONDS = 30L
        const val LAUNCH_TIMEOUT_SECONDS = 20L
        const val RENDER_TIMEOUT_SECONDS = 20L
        const val CLOSE_WAIT_SECONDS = 5L
        const val IDLE_MS = 800L
        const val IDLE_LIMIT_MS = 5_000L
        const val POLL_MS = 100L
        const val WORKERS = 4
        const val MAX_REQUESTS = 150
        const val MAX_RESOURCE_BYTES = 5_000_000
        const val MAX_TOTAL_BYTES = 20_000_000L
        const val MAX_TEXT_CHARS = 3_000_000
        const val MILLION = 1_000_000
        val BLOCKED_TYPES = setOf("Image", "Media", "Font")

        // 대신 받은 응답에서 넘기지 않는 머리(본문은 이미 풀린 그대로 · 길이는 브라우저가 센다)
        val DROPPED_RESPONSE_HEADERS = setOf("content-encoding", "content-length", "transfer-encoding", "connection")
        val DEVTOOLS = Regex("DevTools listening on (ws://\\S+)")
        val BLANK_LINES = Regex("\\n{3,}")
        const val READ_PAGE =
            "JSON.stringify({url: location.href, text: document.body ? document.body.innerText : ''," +
                " links: Array.from(document.querySelectorAll('a[href]')).map(a => a.href)})"
    }
}
