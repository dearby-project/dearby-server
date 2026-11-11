package io.wid.dearby.adaptor.logo

import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

// 로고 자동 받기의 HTTP(#176). 사이트마다 요청 사이 간격을 지키고(기본 1초, robots의 Crawl-delay를 따르되 10초까지), 리다이렉트는
// 직접 따라가며(3번까지) 매 단계 호스트를 확인한다: 사설 · 루프백 · 링크로컬 · 공유 주소로 풀리는 호스트는 부르지 않는다(운영자가 넣은 도메인이
// 안쪽 주소를 가리켜도 서버 안쪽을 부르지 않게). 응답은 상한까지만 읽고 넘으면 버린다. 압축은 받지 않는다(크기 상한을 그대로 지키려고)
class SafeHttp(private val userAgent: String, private val originOverride: String?) {

    class Response(val url: URI, val status: Int, val contentType: String?, val body: ByteArray)

    class Blocked(message: String) : IOException(message)

    private val client = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(Duration.ofSeconds(CONNECT_SECONDS))
        .build()
    private val lastRequest = ConcurrentHashMap<String, Long>()
    private val delays = ConcurrentHashMap<String, Long>()

    fun delay(host: String, seconds: Long) {
        delays[host] = seconds.coerceIn(1, MAX_DELAY_SECONDS) * MILLIS
    }

    // url을 받아 마지막 응답(리다이렉트를 따라간 뒤). 3xx가 끝까지 이어지면 Blocked
    @Throws(IOException::class)
    fun get(url: URI, maxBytes: Int, accept: String): Response {
        var current = url
        repeat(MAX_REDIRECTS + 1) {
            val response = once(current, maxBytes, accept)
            val location = response.headers.firstValue("location").orElse(null)
            if (response.status !in REDIRECTS || location == null) {
                return Response(
                    current,
                    response.status,
                    response.headers.firstValue("content-type").orElse(null),
                    response.body,
                )
            }
            current = current.resolve(location.trim())
        }
        throw Blocked("Too many redirects from $url")
    }

    private class Raw(val status: Int, val headers: java.net.http.HttpHeaders, val body: ByteArray)

    private fun once(url: URI, maxBytes: Int, accept: String): Raw {
        val host = url.host?.lowercase() ?: throw Blocked("No host: $url")
        if (url.scheme !in listOf("http", "https")) throw Blocked("Scheme: $url")
        val target = if (originOverride == null) {
            requirePublic(host)
            url
        } else {
            URI(
                "${originOverride.trimEnd('/')}/$host${url.rawPath.ifEmpty {
                    "/"
                }}${url.rawQuery?.let { "?$it" }.orEmpty()}",
            )
        }
        pace(host)
        val request = HttpRequest.newBuilder(target)
            .timeout(Duration.ofSeconds(REQUEST_SECONDS))
            .header("User-Agent", userAgent)
            .header("Accept", accept)
            .header("Accept-Encoding", "identity")
            .GET()
            .build()
        val response = try {
            client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Interrupted", e)
        }
        // 요청 시간 제한은 머리까지만이라 본문 읽기에도 따로 시간 제한을 둔다(느린 응답이 작업을 붙잡지 않게)
        val stream = response.body()
        val reading = CompletableFuture.supplyAsync { stream.readNBytes(maxBytes + 1) }
        val body = try {
            reading.get(REQUEST_SECONDS, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            throw Blocked("Body timeout: $url").apply { initCause(e) }
        } catch (e: ExecutionException) {
            throw IOException("Body read failed: $url", e)
        } finally {
            stream.close()
        }
        if (body.size > maxBytes) throw Blocked("Too large: $url")
        return Raw(response.statusCode(), response.headers(), body)
    }

    // 같은 호스트에는 간격을 두고 차례로 부른다
    private fun pace(host: String) {
        synchronized(host.intern()) {
            val wait = (lastRequest[host] ?: 0) + (delays[host] ?: MILLIS) - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(wait)
            lastRequest[host] = System.currentTimeMillis()
        }
    }

    private fun requirePublic(host: String) {
        val addresses = try {
            InetAddress.getAllByName(host)
        } catch (e: IOException) {
            throw Blocked("Unresolvable host $host").apply { initCause(e) }
        }
        if (addresses.any(::isInternal)) throw Blocked("Internal address for $host")
    }

    private fun isInternal(address: InetAddress): Boolean {
        val bytes = address.address
        val sharedOrBenchmark = address is Inet4Address &&
            ((bytes[0].toInt() and 0xFF) == 100 && (bytes[1].toInt() and 0xC0) == 64)
        val uniqueLocal = address is Inet6Address && (bytes[0].toInt() and 0xFE) == 0xFC
        return address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress || sharedOrBenchmark || uniqueLocal
    }

    private companion object {
        const val CONNECT_SECONDS = 5L
        const val REQUEST_SECONDS = 15L
        const val MAX_REDIRECTS = 3
        const val MAX_DELAY_SECONDS = 10L
        const val MILLIS = 1000L
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
    }
}
