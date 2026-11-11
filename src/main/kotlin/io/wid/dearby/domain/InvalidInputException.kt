package io.wid.dearby.domain

// 응답 400(adaptor/web/ApiExceptionHandler). 형식이 틀린 요청. detail·logMessage·cause는 AuthenticationFailedException과 같다.
// code는 클라이언트가 구분해야 하는 경우(HANDLE_INVALID 등)에 ProblemDetail의 code 속성으로 실린다.
// code를 세 번째 자리로 넘기는 곳이 있어(ProfileErrors) cause는 이름을 붙여 넘긴다(cause = e).
// properties는 클라이언트가 읽을 값(이메일 인증 코드의 남은 횟수 remainingAttempts 등)이고 ProblemDetail에 그 이름으로 실린다
class InvalidInputException(
    val detail: String,
    logMessage: String = detail,
    val code: String? = null,
    cause: Throwable? = null,
    val properties: Map<String, Any> = emptyMap(),
) : IllegalArgumentException(logMessage, cause)
