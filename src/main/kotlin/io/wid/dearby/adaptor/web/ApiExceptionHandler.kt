package io.wid.dearby.adaptor.web

import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UnprocessableException
import io.wid.dearby.domain.UpstreamFailedException
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import tools.jackson.databind.DatabindException

// 오류 본문은 RFC 9457 ProblemDetail. 응답에는 detail(사용자에게 보여도 되는 문장)과 클라이언트가 구분할 code만 싣고 내부 메시지는 로그에만 남긴다
@RestControllerAdvice
@Suppress("TooManyFunctions") // 함수 하나가 오류 응답 한 가지다
class ApiExceptionHandler {

    private val log = LoggerFactory.getLogger(javaClass)

    // 읽을 수 없는 요청 본문: 파서 메시지에는 보낸 값(토큰·인가 코드)이 들어 있어 응답·로그에 남기지 않는다.
    // 칸의 모양이 틀린 것이면 그 칸의 자리(값이 아닌 이름 · 차례, 예: activity.timetable[3].start)만 붙인다(수집 제출 도구가 이 문장을 Claude에게 돌려줘 고치게 한다)
    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadable(e: HttpMessageNotReadableException): ProblemDetail {
        val path = generateSequence(e.cause) { it.cause }.filterIsInstance<DatabindException>().firstOrNull()
            ?.path?.joinToString("") { ref ->
                when {
                    ref.propertyName != null -> ".${ref.propertyName}"
                    ref.index >= 0 -> "[${ref.index}]"
                    else -> ""
                }
            }?.removePrefix(".")?.ifEmpty { null }
        log.info("400 unreadable request body{}", path?.let { ": $it" }.orEmpty())
        return ProblemDetail.forStatusAndDetail(
            HttpStatus.BAD_REQUEST,
            "요청 본문을 읽을 수 없습니다" + path?.let { " (모양이 틀린 칸: $it)" }.orEmpty(),
        )
    }

    // @Valid 요청 DTO의 검사 실패: 보낸 값은 싣지 않고 틀린 칸 이름만 알린다
    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun invalidBody(e: MethodArgumentNotValidException): ProblemDetail {
        val fields = e.bindingResult.fieldErrors.map { it.field }.distinct().sorted()
        log.info("400 invalid request body: {}", fields)
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "요청 값이 올바르지 않습니다: ${fields.joinToString()}")
    }

    // 경로 변수를 바꾸지 못했다(모르는 제공자 이름 등)
    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    fun typeMismatch(e: MethodArgumentTypeMismatchException): ProblemDetail {
        log.info("400 type mismatch: {}", e.name)
        return ProblemDetail.forStatusAndDetail(
            HttpStatus.BAD_REQUEST,
            if (e.name == "provider") "모르는 로그인 수단입니다" else "요청 값이 올바르지 않습니다: ${e.name}",
        )
    }

    @ExceptionHandler(InvalidInputException::class)
    fun invalidInput(e: InvalidInputException) = problem(HttpStatus.BAD_REQUEST, e.detail, e, e.code)

    @ExceptionHandler(AuthenticationFailedException::class)
    fun authenticationFailed(e: AuthenticationFailedException) = problem(HttpStatus.UNAUTHORIZED, e.detail, e)

    @ExceptionHandler(ForbiddenException::class)
    fun forbidden(e: ForbiddenException) = problem(HttpStatus.FORBIDDEN, e.detail, e, e.code)

    @ExceptionHandler(NotFoundException::class)
    fun notFound(e: NotFoundException) = problem(HttpStatus.NOT_FOUND, e.detail, e, e.code)

    @ExceptionHandler(ConflictException::class)
    fun conflict(e: ConflictException) = problem(HttpStatus.CONFLICT, e.detail, e, e.code).apply {
        e.properties.forEach { (name, value) -> setProperty(name, value) }
    }

    @ExceptionHandler(UnprocessableException::class)
    fun unprocessable(e: UnprocessableException) = problem(HttpStatus.UNPROCESSABLE_CONTENT, e.detail, e, e.code)

    // 남은 시간을 알면 Retry-After 헤더(초)와 본문의 retryAfterSeconds로 함께 알린다. 모르면 지금까지와 같은 본문이다
    @ExceptionHandler(TooManyRequestsException::class)
    fun tooManyRequests(e: TooManyRequestsException): ResponseEntity<ProblemDetail> {
        val problemDetail = problem(HttpStatus.TOO_MANY_REQUESTS, e.detail, e, e.code)
        val seconds = e.retryAfter?.let { (it.toMillis() + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND }
            ?: return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(problemDetail)
        problemDetail.setProperty("retryAfterSeconds", seconds)
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
            .header(HttpHeaders.RETRY_AFTER, seconds.toString())
            .body(problemDetail)
    }

    @ExceptionHandler(UpstreamFailedException::class)
    fun upstreamFailed(e: UpstreamFailedException) = problem(HttpStatus.BAD_GATEWAY, e.detail, e)

    @ExceptionHandler(ServiceUnavailableException::class)
    fun serviceUnavailable(e: ServiceUnavailableException) =
        problem(HttpStatus.SERVICE_UNAVAILABLE, e.detail, e, e.code)

    // 정상적인 요청 실패(4xx)와 설정 없음·외부 서비스 실패(5xx)라 info로 남긴다. 외부 실패의 자세한 원인은 호출한 쪽이 warn으로 남긴다
    private fun problem(status: HttpStatus, detail: String, e: RuntimeException, code: String? = null): ProblemDetail {
        log.info("{} {}", status.value(), e.message)
        return ProblemDetail.forStatusAndDetail(status, detail).apply { code?.let { setProperty("code", it) } }
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1000L
    }
}
