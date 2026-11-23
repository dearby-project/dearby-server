package io.wid.dearby.adaptor.web.v1.recommendationlab

import io.wid.dearby.application.card.RateWindows
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.TooManyRequestsException
import jakarta.servlet.http.HttpServletRequest
import org.springframework.core.MethodParameter
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpInputMessage
import org.springframework.http.converter.HttpMessageConverter
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.lang.reflect.Type
import java.net.InetAddress
import java.time.Duration

/**
 * 추천 실험실의 횟수 제한(docs/api/recommendation.md "추천 시뮬레이션" › "한도"). 로그인이 없어 요청 주소마다 1분 고정 창으로 센다
 * (RateWindows, 게스트 명함 받기와 같은 방식. 서버 메모리에만 센다). 시뮬레이션은 모든 요청 주소를 합친 수도 센다.
 * 요청 주소는 이 서버 앞의 프록시(같은 컴퓨터의 nginx)가 넘긴 X-Forwarded-For의 마지막 값(프록시가 붙인 것)이고, 프록시를 거치지 않은 요청이면
 * 연결한 주소다. 넘으면 429와 Retry-After
 */
@Component
class RecommendationLabGuard(properties: RecommendationLabProperties) {

    private val simulations = RateWindows<String>(properties.ratePerMinute, WINDOW)
    private val allSimulations = RateWindows<String>(properties.totalRatePerMinute, WINDOW)
    private val reads = RateWindows<String>(properties.readRatePerMinute, WINDOW)

    // @throws TooManyRequestsException 그 요청 주소나 모두가 1분 한도를 넘었을 때
    @Throws(TooManyRequestsException::class)
    fun simulation(request: HttpServletRequest) {
        val client = client(request)
        simulations.count(client)?.let { throw limited(it) }
        allSimulations.count(ALL)?.let { throw limited(it) }
    }

    // @throws TooManyRequestsException 그 요청 주소가 1분 한도를 넘었을 때
    @Throws(TooManyRequestsException::class)
    fun read(request: HttpServletRequest) {
        reads.count(client(request))?.let { throw limited(it) }
    }

    private fun client(request: HttpServletRequest): String {
        val remote = request.remoteAddr.orEmpty()
        val forwarded = request.getHeader(FORWARDED_FOR)?.split(',')?.lastOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        return if (forwarded != null && local(remote)) forwarded else remote
    }

    // 같은 컴퓨터 · 사설망(도커 브리지)에서 온 연결인지. 주소 글자만 읽는다(이름 풀이를 하지 않는다)
    private fun local(address: String): Boolean = runCatching {
        val parsed = InetAddress.ofLiteral(address)
        parsed.isLoopbackAddress || parsed.isSiteLocalAddress
    }.getOrDefault(false)

    private fun limited(retryAfter: Duration) = TooManyRequestsException(
        "요청이 너무 잦습니다. 잠시 뒤 다시 시도해 주세요",
        "Recommendation lab rate limited",
        RATE_LIMITED,
        retryAfter,
    )

    private companion object {
        val WINDOW: Duration = Duration.ofMinutes(1)
        const val ALL = "*"
        const val FORWARDED_FOR = "X-Forwarded-For"
        const val RATE_LIMITED = "RECOMMENDATION_LAB_RATE_LIMITED"
    }
}

/**
 * 추천 실험실 요청 본문의 크기 한도(64KB). Content-Length가 넘으면 읽기 전에 400이고, 길이를 미리 알리지 않은 본문은 한도를 넘는 순간 읽기를
 * 멈춘다(읽을 수 없는 본문, 400). 실험실 컨트롤러의 본문에만 붙는다
 */
@ControllerAdvice(assignableTypes = [RecommendationLabController::class])
class RecommendationLabBodyLimit : RequestBodyAdviceAdapter() {

    override fun supports(
        methodParameter: MethodParameter,
        targetType: Type,
        converterType: Class<out HttpMessageConverter<*>>,
    ) = true

    override fun beforeBodyRead(
        inputMessage: HttpInputMessage,
        parameter: MethodParameter,
        targetType: Type,
        converterType: Class<out HttpMessageConverter<*>>,
    ): HttpInputMessage {
        if (inputMessage.headers.contentLength > MAX_BODY_BYTES) {
            throw InvalidInputException("요청 본문이 너무 큽니다", "Recommendation lab body too large", BODY_TOO_LARGE)
        }
        val body = Limited(inputMessage.body)
        return object : HttpInputMessage {
            override fun getHeaders(): HttpHeaders = inputMessage.headers
            override fun getBody(): InputStream = body
        }
    }

    private class Limited(input: InputStream) : FilterInputStream(input) {
        private var read = 0L

        override fun read(): Int = super.read().also { if (it >= 0) count(1) }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also {
            if (it >
                0
            ) {
                count(it)
            }
        }

        private fun count(bytes: Int) {
            read += bytes
            if (read > MAX_BODY_BYTES) throw IOException("Recommendation lab body too large")
        }
    }

    companion object {
        const val MAX_BODY_BYTES = 64L * 1024
        const val BODY_TOO_LARGE = "RECOMMENDATION_LAB_BODY_TOO_LARGE"
    }
}
