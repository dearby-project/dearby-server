package io.wid.dearby.adaptor.web

import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import org.springframework.core.MethodParameter
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer
import java.util.UUID

// 컨트롤러 인자 User: resource server 필터가 확인한 access token으로 우리 User를 만든다(WebConfig가 등록한다).
// id는 sub, roles는 권한 가운데 ROLE_ 접두어를 뗀 이름이 UserRole인 것만 쓴다(모르는 값과 다른 종류의 권한은 버린다).
// 토큰만 보고 DB는 보지 않는다. 계정이 있는지는 지금처럼 필요한 서비스가 본다.
// User?(비로그인으로도 부르는 @PermitAll 핸들러)로 받으면 비로그인일 때 null이다. User로 받는데 비로그인이면 Spring Security의
// 인증 예외를 던진다: 인증 진입점이 지금과 같은 401과 WWW-Authenticate: Bearer를 낸다(ApiExceptionHandler의 401에는 그 헤더가 없다)
class UserArgumentResolver : HandlerMethodArgumentResolver {

    override fun supportsParameter(parameter: MethodParameter) = parameter.parameterType == User::class.java

    override fun resolveArgument(
        parameter: MethodParameter,
        mavContainer: ModelAndViewContainer?,
        webRequest: NativeWebRequest,
        binderFactory: WebDataBinderFactory?,
    ): User? {
        // 비로그인(익명)이면 Spring Security의 요청 래퍼가 null을 준다
        val authentication = webRequest.userPrincipal as? JwtAuthenticationToken
        if (authentication == null) {
            if (parameter.isOptional) return null
            throw AuthenticationCredentialsNotFoundException("access token이 필요합니다")
        }
        val authorities = authentication.authorities.map { it.authority }
        return User(
            id = UUID.fromString(authentication.token.subject),
            roles = UserRole.entries.filter { "$ROLE_PREFIX${it.name}" in authorities },
        )
    }

    private companion object {
        // application.yaml의 spring.security.oauth2.resourceserver.jwt.authority-prefix와 같아야 한다
        const val ROLE_PREFIX = "ROLE_"
    }
}
