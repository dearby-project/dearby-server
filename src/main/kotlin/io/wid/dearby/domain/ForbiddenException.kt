package io.wid.dearby.domain

// 응답 403(adaptor/web/ApiExceptionHandler). 토큰의 사용자가 그 자원을 다룰 수 없을 때(다른 사용자의 프로젝트 등).
// 역할이 모자란 403(@RolesAllowed)은 Spring Security가 따로 낸다. detail·logMessage는 AuthenticationFailedException과 같다.
// code는 클라이언트가 구분해야 하는 경우(GOOGLE_PLAY_ACCESS_DENIED 등)에 ProblemDetail의 code 속성으로 실린다
class ForbiddenException(val detail: String, logMessage: String = detail, val code: String? = null) :
    RuntimeException(logMessage)
