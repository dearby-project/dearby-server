package io.wid.dearby.adaptor.security

import jakarta.annotation.security.DenyAll
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.stereotype.Component
import org.springframework.web.method.HandlerMethod
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping

// 기본 거부: 필터가 모든 요청을 통과시키므로(SecurityConfig) 우리 핸들러는 모두 인가 애너테이션(@RolesAllowed·@PermitAll·@DenyAll, 메서드나 클래스)을 달아야 한다.
// 하나라도 빠지면 기동하지 않는다. Spring 기본 에러 핸들러처럼 이 프로젝트 패키지 밖의 핸들러는 보지 않는다
@Component
class AuthorizationAnnotationCheck(
    @Qualifier("requestMappingHandlerMapping") private val requestMappingHandlerMapping: RequestMappingHandlerMapping,
) : SmartInitializingSingleton {

    override fun afterSingletonsInstantiated() {
        val missing = requestMappingHandlerMapping.handlerMethods
            .filterValues { it.beanType.name.startsWith(BASE_PACKAGE) && !it.hasAuthorization() }
            .map { (mapping, method) -> "${method.beanType.simpleName}.${method.method.name} $mapping" }
        check(missing.isEmpty()) { "인가 애너테이션(@RolesAllowed·@PermitAll·@DenyAll)이 없는 핸들러: $missing" }
    }

    private fun HandlerMethod.hasAuthorization() = ANNOTATIONS.any {
        AnnotatedElementUtils.hasAnnotation(method, it) || AnnotatedElementUtils.hasAnnotation(beanType, it)
    }

    private companion object {
        const val BASE_PACKAGE = "io.wid.dearby."
        val ANNOTATIONS = listOf(RolesAllowed::class.java, PermitAll::class.java, DenyAll::class.java)
    }
}
