package io.wid.dearby.domain

import java.time.Duration

// 응답 429(adaptor/web/ApiExceptionHandler). 횟수 제한에 걸린 요청.
// detail·logMessage·code는 ConflictException과 같다. retryAfter는 다시 할 수 있을 때까지 남은 시간이고(모르면 null)
// 있으면 Retry-After 헤더와 ProblemDetail의 retryAfterSeconds(초, 올림)로 실린다
class TooManyRequestsException(
    val detail: String,
    logMessage: String = detail,
    val code: String? = null,
    val retryAfter: Duration? = null,
) : RuntimeException(logMessage)
