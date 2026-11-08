package io.wid.dearby.domain

// 응답 404(adaptor/web/ApiExceptionHandler). detail·logMessage는 AuthenticationFailedException과 같다.
// code는 클라이언트가 구분해야 하는 경우(PROFILE_NOT_FOUND 등)에 ProblemDetail의 code 속성으로 실린다
class NotFoundException(val detail: String, logMessage: String = detail, val code: String? = null) :
    NoSuchElementException(logMessage)
