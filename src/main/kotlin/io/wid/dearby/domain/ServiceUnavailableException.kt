package io.wid.dearby.domain

// 응답 503(adaptor/web/ApiExceptionHandler). 이 환경에 설정이 없어 쓸 수 없는 기능. code는 ProblemDetail의 code 속성(PROVIDER_DISABLED 등)
class ServiceUnavailableException(val detail: String, logMessage: String = detail, val code: String? = null) :
    RuntimeException(logMessage)
