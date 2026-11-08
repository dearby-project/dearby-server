package io.wid.dearby.domain

// 응답 502(adaptor/web/ApiExceptionHandler). 외부 서비스(디스코드·애플·구글)가 응답하지 않거나 예상하지 못한 오류를 냈다.
// detail·logMessage·cause는 AuthenticationFailedException과 같다
class UpstreamFailedException(val detail: String, logMessage: String = detail, cause: Throwable? = null) :
    RuntimeException(logMessage, cause)
