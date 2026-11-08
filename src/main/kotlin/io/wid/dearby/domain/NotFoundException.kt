package io.wid.dearby.domain

// 응답 404(adaptor/web/ApiExceptionHandler). detail·logMessage는 AuthenticationFailedException과 같다
class NotFoundException(val detail: String, logMessage: String = detail) : NoSuchElementException(logMessage)
