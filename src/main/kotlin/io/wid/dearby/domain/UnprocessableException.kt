package io.wid.dearby.domain

// 응답 422(adaptor/web/ApiExceptionHandler). 형식은 맞지만 그 값으로는 할 수 없는 요청(외부 서비스가 사용자가 보낸 증표를 받지 않았을 때 등).
// detail·logMessage·code는 ConflictException과 같다
class UnprocessableException(val detail: String, logMessage: String = detail, val code: String? = null) :
    RuntimeException(logMessage)
