package io.wid.dearby.batch.fetch

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.time.Duration

// fetch_page 도구: 공개 페이지를 받아 글과 링크로 바꾼다(1세대 JsoupPageFetcher · UrlGuard).
// https만, 사설 · 내부 주소로 풀리는 호스트 금지(리다이렉트마다 다시 본다), HTML만, 3MB까지.
// 본문이 거의 빈 페이지(스크립트로 그리는 페이지)는 HTML에 이미 실린 데이터(메타 설명 · JSON-LD · __NEXT_DATA__ 등의 글)를 덧붙이고
// sparse로 표시한다: 브라우저 렌더링(BrowserRenderer)을 켰으면 그것으로 다시 그린다(docs/api/collection.md "브라우저 렌더링").
// 렌더링 경로의 요청도 모두 exchange로 이 검사를 지난다
@Component
class PageFetcher(private val json: JsonMapper) {

    // sparse: 본문 글이 SPARSE_CHARS보다 짧았다(스크립트로 그리는 페이지일 수 있다). rendered: 브라우저로 그린 글이다
    data class Page(
        val url: String,
        val text: String,
        val links: List<String>,
        val sparse: Boolean = false,
        val rendered: Boolean = false,
    )

    // 렌더링 경로의 요청 하나의 응답(리다이렉트를 따라간 뒤)
    class Exchange(val url: String, val status: Int, val headers: Map<String, List<String>>, val body: ByteArray)

    class FetchException(message: String) : RuntimeException(message)

    private val client = HttpClient.newBuilder()
        .connectTimeout(TIMEOUT)
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    fun fetch(url: String): Page {
        val (target, response) = follow(parse(url)) { uri ->
            HttpRequest.newBuilder(uri).timeout(TIMEOUT).header("User-Agent", USER_AGENT).GET().build()
        }
        if (response.statusCode() != OK) {
            response.body().close()
            throw FetchException("HTTP ${response.statusCode()}")
        }
        val type = response.headers().firstValue("Content-Type").orElse("")
        if (!type.contains("html", ignoreCase = true)) {
            response.body().close()
            throw FetchException("HTML이 아님: $type")
        }
        val bytes = read(response.body(), MAX_BYTES)
        val charset = CHARSET.find(type)?.groupValues?.get(1)
            ?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: StandardCharsets.UTF_8
        val document = Jsoup.parse(String(bytes, charset), target.toString())
        val text = document.body().text()
        val sparse = text.length < SPARSE_CHARS
        return Page(
            url = target.toString(),
            text = if (sparse) text + embedded(document)?.let { "\n\n[페이지에 실린 데이터]\n$it" }.orEmpty() else text,
            links = document.select("a[href]").map { it.absUrl("href") }.filter { it.startsWith("http") }.distinct(),
            sparse = sparse,
        )
    }

    /**
     * 브라우저 렌더링의 요청 하나를 대신 보낸다(BrowserRenderer가 가로챈 요청). fetch와 같은 검사(https, 사설 · 내부 주소 금지,
     * 리다이렉트마다 다시 검사)를 지나고 응답 본문은 maxBytes까지다. 상태 코드는 가리지 않는다(브라우저에 그대로 넘긴다).
     * @throws FetchException 검사에 걸리거나 너무 클 때
     */
    @Throws(FetchException::class, java.io.IOException::class)
    fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?, maxBytes: Int): Exchange {
        if (method !in EXCHANGE_METHODS) throw FetchException("보내지 않는 방식: $method")
        var first = true
        val (target, response) = follow(parse(url)) { uri ->
            val builder = HttpRequest.newBuilder(uri).timeout(TIMEOUT)
            headers.forEach { (name, value) ->
                if (name.lowercase() !in DROPPED_HEADERS) runCatching { builder.header(name, value) }
            }
            builder.setHeader("User-Agent", USER_AGENT)
            // 리다이렉트 뒤에는 본문 없이 GET(브라우저와 같다)
            val publisher = if (first && body != null && method == "POST") {
                HttpRequest.BodyPublishers.ofByteArray(body)
            } else {
                HttpRequest.BodyPublishers.noBody()
            }
            builder.method(if (first) method else "GET", publisher).build().also { first = false }
        }
        return Exchange(
            target.toString(),
            response.statusCode(),
            response.headers().map(),
            read(response.body(), maxBytes),
        )
    }

    // 리다이렉트를 하나씩 따라가며 주소마다 검사한다. 마지막 응답(본문을 읽지 않은 것)과 그 주소
    private fun follow(start: URI, request: (URI) -> HttpRequest): Pair<URI, HttpResponse<InputStream>> {
        var target = guard(start)
        repeat(MAX_REDIRECTS + 1) {
            val response = client.send(request(target), HttpResponse.BodyHandlers.ofInputStream())
            if (response.statusCode() !in REDIRECTS) return target to response
            response.body().close()
            val location = response.headers().firstValue("Location").orElseThrow { FetchException("리다이렉트 주소 없음") }
            target = guard(
                runCatching { target.resolve(location.trim()) }.getOrElse { throw FetchException("리다이렉트 주소가 올바르지 않음") },
            )
        }
        throw FetchException("리다이렉트가 ${MAX_REDIRECTS}번을 넘음")
    }

    private fun parse(url: String): URI = runCatching { URI(url.trim()) }.getOrElse {
        throw FetchException("주소가 올바르지 않음: $url")
    }

    // https만, 사설 · 내부 주소로 풀리는 호스트는 막는다
    fun guard(uri: URI): URI {
        val host = uri.host?.lowercase() ?: throw FetchException("호스트 없음: $uri")
        if (uri.scheme?.lowercase() != "https") throw FetchException("https가 아님: $uri")
        if (resolvesToPrivate(host)) throw FetchException("사설 · 내부 주소로 연결됨: $host")
        return uri
    }

    // 이름을 못 풀면 연결도 안 되므로 막는다
    private fun resolvesToPrivate(host: String): Boolean = try {
        InetAddress.getAllByName(host).any {
            it.isLoopbackAddress || it.isSiteLocalAddress || it.isLinkLocalAddress || it.isAnyLocalAddress ||
                it.isMulticastAddress || isUniqueLocal(it)
        }
    } catch (_: UnknownHostException) {
        true
    }

    // IPv6 고유 로컬(fc00::/7). isSiteLocalAddress는 옛 fec0::/10만 본다
    private fun isUniqueLocal(address: InetAddress): Boolean =
        address.address.size == IPV6_BYTES && (address.address[0].toInt() and ULA_MASK) == ULA_PREFIX

    private fun read(input: InputStream, maxBytes: Int): ByteArray {
        val buffer = ByteArrayOutputStream()
        input.use {
            val chunk = ByteArray(CHUNK)
            while (true) {
                val read = it.read(chunk)
                if (read < 0) break
                buffer.write(chunk, 0, read)
                if (buffer.size() > maxBytes) throw FetchException("${maxBytes / KB}KB 초과")
            }
        }
        return buffer.toByteArray()
    }

    // 스크립트로 그리는 페이지가 HTML에 실어 두는 글: 제목 · 메타 설명, noscript, JSON-LD, Next.js · Nuxt의 페이지 데이터에 든 글.
    // 브라우저 없이 얻는 가벼운 길이다. 없으면 null
    private fun embedded(document: Document): String? {
        val parts = LinkedHashSet<String>()
        document.title().trim().takeIf { it.isNotEmpty() }?.let(parts::add)
        document.select("meta[name=description], meta[property=og:title], meta[property=og:description]")
            .map { it.attr("content").trim() }.filter { it.isNotEmpty() }.forEach(parts::add)
        document.select("noscript").map { Jsoup.parse(it.html()).text().trim() }.filter { it.isNotEmpty() }
            .forEach(parts::add)
        document.select("script[type=application/ld+json], script#__NEXT_DATA__, script#__NUXT_DATA__")
            .forEach { script -> runCatching { json.readTree(script.data()) }.getOrNull()?.let { strings(it, parts) } }
        return parts.joinToString("\n").take(MAX_EMBEDDED_CHARS).ifEmpty { null }
    }

    // JSON 안의 글 값 가운데 사람이 읽는 글로 보이는 것(공백이나 한글이 든 것, 주소 · 경로는 뺀다)을 순서대로 모은다
    private fun strings(node: JsonNode, out: MutableSet<String>) {
        when {
            node.isString -> node.asString().trim().takeIf { value ->
                value.length >= 2 && !value.startsWith("http") && !value.startsWith("/") &&
                    (value.contains(' ') || value.any { it in '가'..'힣' })
            }?.let(out::add)

            node.isContainer -> node.values().forEach { strings(it, out) }
        }
    }

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(15)
        val REDIRECTS = 300..399
        const val OK = 200
        const val MAX_REDIRECTS = 3
        const val KB = 1000
        const val MAX_BYTES = 3_000_000
        const val CHUNK = 8192
        const val SPARSE_CHARS = 300 // 이보다 짧은 본문은 스크립트로 그리는 페이지로 본다
        const val MAX_EMBEDDED_CHARS = 20_000
        const val IPV6_BYTES = 16
        const val ULA_MASK = 0xfe
        const val ULA_PREFIX = 0xfc
        const val USER_AGENT = "DearbyCollector/2.0 (+https://dearby.wid.io.kr)"
        val CHARSET = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE)
        val EXCHANGE_METHODS = setOf("GET", "HEAD", "POST")

        // 브라우저 요청에서 넘기지 않는 머리: Java HttpClient가 막는 것, 압축(응답을 그대로 브라우저에 넘기므로 압축하지 않게), 쿠키
        val DROPPED_HEADERS = setOf(
            "host", "connection", "content-length", "expect", "upgrade", "keep-alive", "transfer-encoding", "te",
            "accept-encoding", "cookie", "proxy-authorization", "user-agent",
        )
    }
}
