package io.wid.dearby.adaptor.logo

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Flow
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

// 로고 자동 받기의 HTTP(#176). 같은 호스트는 차례로(앞 요청이 끝난 뒤) 간격을 두고 부른다(기본 1초, robots의 Crawl-delay를 따르되 10초까지).
// 리다이렉트는 직접 따라가며(3번까지) 매 단계 check(robots · 요청 수)를 부르고 호스트를 확인한다: 공용 유니캐스트가 아닌 주소(사설 · 루프백 ·
// 링크로컬 · 공유 · 예약 · NAT64 · 6to4 등)로 풀리는 호스트는 부르지 않는다(운영자가 넣은 도메인이 안쪽을 가리켜도 서버 안쪽을 부르지 않게).
// 확인 바로 뒤에 연결해 DNS를 다시 푸는 틈을 줄인다(HttpClient가 이름을 다시 풀므로 완전히 막지는 못한다. JVM은 성공한 풀기를 30초 기억한다).
// 응답 하나(머리와 본문)에 시간 제한 15초를 한 번에 걸고 본문은 상한까지만 받는다. 압축은 받지 않는다
class SafeHttp(private val userAgent: String, private val originOverride: String?) {

    class Response(val url: URI, val status: Int, val body: ByteArray)

    class Blocked(message: String) : IOException(message)

    private val client = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(Duration.ofSeconds(CONNECT_SECONDS))
        .build()
    private val locks = ConcurrentHashMap<String, Any>()
    private val lastRequest = ConcurrentHashMap<String, Long>()
    private val delays = ConcurrentHashMap<String, Long>()

    fun delay(host: String, seconds: Long) {
        delays[host] = seconds.coerceIn(1, MAX_DELAY_SECONDS) * MILLIS
    }

    // url을 받아 마지막 응답(리다이렉트를 따라간 뒤). check는 매 요청 전에 부른다(막을 때 Blocked를 던진다)
    @Throws(IOException::class)
    fun get(url: URI, maxBytes: Int, accept: String, check: (URI) -> Unit = {}): Response {
        var current = url
        repeat(MAX_REDIRECTS + 1) {
            check(current)
            val response = once(current, maxBytes, accept)
            val location = response.headers().firstValue("location").orElse(null)
            if (response.statusCode() !in REDIRECTS || location == null) {
                return Response(current, response.statusCode(), response.body())
            }
            current = runCatching { current.resolve(location.trim()) }.getOrNull()
                ?: throw Blocked("Bad redirect from $current")
        }
        throw Blocked("Too many redirects from $url")
    }

    private fun once(url: URI, maxBytes: Int, accept: String): HttpResponse<ByteArray> {
        val host = url.host?.lowercase() ?: throw Blocked("No host: $url")
        if (url.scheme !in listOf("http", "https")) throw Blocked("Scheme: $url")
        synchronized(locks.computeIfAbsent(host) { Any() }) {
            val wait = (lastRequest[host] ?: 0) + (delays[host] ?: MILLIS) - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(wait)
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
            try {
                return send(target, maxBytes, accept)
            } finally {
                lastRequest[host] = System.currentTimeMillis()
            }
        }
    }

    private fun send(target: URI, maxBytes: Int, accept: String): HttpResponse<ByteArray> {
        val request = HttpRequest.newBuilder(target)
            .header("User-Agent", userAgent)
            .header("Accept", accept)
            .header("Accept-Encoding", "identity")
            .GET()
            .build()
        val future = client.sendAsync(request) { LimitedBody(maxBytes) }
        return try {
            future.get(REQUEST_SECONDS, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            future.cancel(true)
            throw Blocked("Timeout: $target").apply { initCause(e) }
        } catch (e: ExecutionException) {
            throw e.cause as? IOException ?: IOException("Request failed: $target", e)
        } catch (e: InterruptedException) {
            future.cancel(true)
            Thread.currentThread().interrupt()
            throw IOException("Interrupted", e)
        }
    }

    // 본문을 maxBytes까지 모은다. 넘으면 받기를 멈추고 Blocked로 끝낸다
    private class LimitedBody(private val maxBytes: Int) : HttpResponse.BodySubscriber<ByteArray> {
        private val result = CompletableFuture<ByteArray>()
        private val buffer = ByteArrayOutputStream()
        private var subscription: Flow.Subscription? = null

        override fun getBody(): CompletionStage<ByteArray> = result

        override fun onSubscribe(subscription: Flow.Subscription) {
            this.subscription = subscription
            subscription.request(Long.MAX_VALUE)
        }

        override fun onNext(item: List<ByteBuffer>) {
            if (result.isDone) return
            item.forEach { chunk -> buffer.write(ByteArray(chunk.remaining()).also(chunk::get)) }
            if (buffer.size() > maxBytes) {
                subscription?.cancel()
                result.completeExceptionally(Blocked("Too large"))
            }
        }

        override fun onError(throwable: Throwable) {
            result.completeExceptionally(throwable)
        }

        override fun onComplete() {
            result.complete(buffer.toByteArray())
        }
    }

    private fun requirePublic(host: String) {
        val addresses = try {
            InetAddress.getAllByName(host)
        } catch (e: IOException) {
            throw Blocked("Unresolvable host $host").apply { initCause(e) }
        }
        if (addresses.any { !isPublicUnicast(it) }) throw Blocked("Non-public address for $host")
    }

    // 공용 유니캐스트만 받는다: 자바가 아는 범위(루프백 · 사설 · 링크로컬 · 멀티캐스트 · 0.0.0.0)에 RESERVED를 더해 막는다
    private fun isPublicUnicast(address: InetAddress): Boolean {
        val known = address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        return !known && RESERVED.none { it.contains(address) }
    }

    // CIDR 범위 하나
    private class Cidr(text: String) {
        private val network = InetAddress.getByName(text.substringBefore('/')).address
        private val bits = text.substringAfter('/').toInt()

        fun contains(address: InetAddress): Boolean {
            val bytes = address.address
            if (bytes.size != network.size) return false
            return (0 until bits).all { bit ->
                val mask = 1 shl (BYTE_BITS - 1 - bit % BYTE_BITS)
                (bytes[bit / BYTE_BITS].toInt() and mask) == (network[bit / BYTE_BITS].toInt() and mask)
            }
        }
    }

    private companion object {
        const val CONNECT_SECONDS = 5L
        const val REQUEST_SECONDS = 15L
        const val MAX_REDIRECTS = 3
        const val MAX_DELAY_SECONDS = 10L
        const val MILLIS = 1000L
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
        const val BYTE_BITS = 8

        // 0/8, 공유 100.64/10, 192.0.0/24, 문서용 192.0.2/24 · 198.51.100/24 · 203.0.113/24, 시험 198.18/15, 예약 · 방송 240/4,
        // IPv4 호환 ::/96, NAT64 64:ff9b::/96, 문서용 2001:db8::/32, 6to4 2002::/16, 고유 지역 fc00::/7
        val RESERVED = listOf(
            "0.0.0.0/8", "100.64.0.0/10", "192.0.0.0/24", "192.0.2.0/24", "198.18.0.0/15", "198.51.100.0/24",
            "203.0.113.0/24", "240.0.0.0/4", "::/96", "64:ff9b::/96", "2001:db8::/32", "2002::/16", "fc00::/7",
        ).map(::Cidr)
    }
}
