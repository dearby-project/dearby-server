package io.wid.dearby.domain

// 응답 400(adaptor/web/ApiExceptionHandler). 형식이 틀린 요청. detail·logMessage·cause는 AuthenticationFailedException과 같다.
// code는 클라이언트가 구분해야 하는 경우(HANDLE_INVALID 등)에 ProblemDetail의 code 속성으로 실린다.
// code를 세 번째 자리로 넘기는 곳이 있어(ProfileErrors) cause는 이름을 붙여 넘긴다(cause = e)
class InvalidInputException(
    val detail: String,
    logMessage: String = detail,
    val code: String? = null,
    cause: Throwable? = null,
) : IllegalArgumentException(logMessage, cause)
