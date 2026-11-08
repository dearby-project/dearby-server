package io.wid.dearby.domain

// 응답 400(adaptor/web/ApiExceptionHandler). 형식이 틀린 요청. detail·logMessage는 AuthenticationFailedException과 같다
class InvalidInputException(val detail: String, logMessage: String = detail) : IllegalArgumentException(logMessage)
