package io.wid.dearby.batch.fetch

import org.jsoup.Jsoup
import org.springframework.stereotype.Component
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
// https만, 사설 · 내부 주소로 풀리는 호스트 금지(리다이렉트마다 다시 본다), HTML만, 3MB까지
@Component
class PageFetcher {

    data class Page(val url: String, val text: String, val links: List<String>)

    class FetchException(message: String) : RuntimeException(message)

    private val client = HttpClient.newBuilder()
        .connectTimeout(TIMEOUT)
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    fun fetch(url: String): Page {
        var target = check(runCatching { URI(url) }.getOrElse { throw FetchException("주소가 올바르지 않음: $url") })
        repeat(MAX_REDIRECTS + 1) {
            val response = client.send(
                HttpRequest.newBuilder(target).timeout(TIMEOUT).header("User-Agent", USER_AGENT).GET().build(),
                HttpResponse.BodyHandlers.ofInputStream(),
            )
            val status = response.statusCode()
            if (status in REDIRECTS) {
                response.body().close()
                val location = response.headers().firstValue("Location")
                    .orElseThrow { FetchException("리다이렉트 주소 없음") }
                target = check(target.resolve(location))
                return@repeat
            }
            if (status != OK) {
                response.body().close()
                throw FetchException("HTTP $status")
            }
            val document = Jsoup.parse(read(response), target.toString())
            return Page(
                url = target.toString(),
                text = document.body().text(),
                links = document.select("a[href]").map {
                    it.absUrl("href")
                }.filter { it.startsWith("http") }.distinct(),
            )
        }
        throw FetchException("리다이렉트가 ${MAX_REDIRECTS}번을 넘음")
    }

    private fun check(uri: URI): URI {
        val host = uri.host?.lowercase() ?: throw FetchException("호스트 없음: $uri")
        if (uri.scheme != "https") throw FetchException("https가 아님: $uri")
        if (resolvesToPrivate(host)) throw FetchException("사설 · 내부 주소로 연결됨: $host")
        return uri
    }

    // 이름을 못 풀면 연결도 안 되므로 막는다
    private fun resolvesToPrivate(host: String): Boolean = try {
        InetAddress.getAllByName(host).any {
            it.isLoopbackAddress || it.isSiteLocalAddress || it.isLinkLocalAddress || it.isAnyLocalAddress
        }
    } catch (_: UnknownHostException) {
        true
    }

    private fun read(response: HttpResponse<InputStream>): String {
        val type = response.headers().firstValue("Content-Type").orElse("")
        if (!type.contains("html", ignoreCase = true)) {
            response.body().close()
            throw FetchException("HTML이 아님: $type")
        }
        val buffer = ByteArrayOutputStream()
        response.body().use { input ->
            val chunk = ByteArray(CHUNK)
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                buffer.write(chunk, 0, read)
                if (buffer.size() > MAX_BYTES) throw FetchException("${MAX_BYTES / MB}MB 초과")
            }
        }
        val charset = CHARSET.find(type)?.groupValues?.get(1)
            ?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: StandardCharsets.UTF_8
        return buffer.toString(charset)
    }

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(15)
        val REDIRECTS = 300..399
        const val OK = 200
        const val MAX_REDIRECTS = 3
        const val MB = 1_000_000
        const val MAX_BYTES = 3 * MB
        const val CHUNK = 8192
        const val USER_AGENT = "DearbyCollector/2.0 (+https://dearby.wid.io.kr)"
        val CHARSET = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE)
    }
}
