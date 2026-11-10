package io.wid.dearby.domain

// 응답 429(adaptor/web/ApiExceptionHandler). 횟수 제한에 걸린 요청.
// detail·logMessage·code는 ConflictException과 같다
class TooManyRequestsException(val detail: String, logMessage: String = detail, val code: String? = null) :
    RuntimeException(logMessage)
