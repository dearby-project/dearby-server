package io.wid.dearby.adaptor.security

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain

// 세션 없이 Bearer access token만 본다(리소스 서버, JwtConfig의 디코더). 필터 단계에서는 요청을 모두 통과시키고,
// 인가는 핸들러에 붙인 표준 애너테이션(@RolesAllowed·@PermitAll·@DenyAll)이 정한다(빠진 핸들러는 AuthorizationAnnotationCheck가 기동 때 막는다).
// Bearer가 붙어 있으면 어느 경로든 필터가 먼저 확인하므로 잘못됐거나 만료된 토큰은 핸들러 전에 401이다(앱은 refresh·로그인에 토큰을 붙이지 않는다).
// roles 클레임을 ROLE_ 권한으로 바꾸는 일은 Boot 속성(spring.security.oauth2.resourceserver.jwt.*, application.yaml)이 맡는다
@Configuration
@EnableMethodSecurity(jsr250Enabled = true)
class SecurityConfig {

    @Bean
    fun securityFilterChain(httpSecurity: HttpSecurity): SecurityFilterChain {
        httpSecurity {
            csrf { disable() }
            cors { disable() }
            sessionManagement { sessionCreationPolicy = SessionCreationPolicy.STATELESS }
            authorizeHttpRequests { authorize(anyRequest, permitAll) }
            oauth2ResourceServer { jwt { } }
        }
        return httpSecurity.build()
    }
}
