package io.wid.dearby.domain

// 응답 403(adaptor/web/ApiExceptionHandler). 토큰의 사용자가 그 자원을 다룰 수 없을 때(다른 사용자의 프로젝트 등).
// 역할이 모자란 403(@RolesAllowed)은 Spring Security가 따로 낸다. detail·logMessage는 AuthenticationFailedException과 같다
class ForbiddenException(val detail: String, logMessage: String = detail) : RuntimeException(logMessage)
