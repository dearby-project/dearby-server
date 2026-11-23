package io.wid.dearby.adaptor.web.v1.collection

import io.wid.dearby.application.collection.CollectorTokenService
import org.springframework.core.MethodParameter
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer
import java.util.UUID

// 수집 API(/v1/collector/**)를 부른 배치. 사람 로그인(Bearer JWT)이 아니라 X-Collector-Token 머리의 서비스 토큰으로 안다.
// 핸들러는 @PermitAll이고 이 인자를 받는 것이 곧 인가다: 토큰이 없거나 틀리거나 거둔 것이면 401(ApiExceptionHandler)
data class CollectorClient(val tokenId: UUID, val name: String)

class CollectorClientArgumentResolver(private val tokenService: CollectorTokenService) : HandlerMethodArgumentResolver {

    override fun supportsParameter(parameter: MethodParameter) = parameter.parameterType == CollectorClient::class.java

    override fun resolveArgument(
        parameter: MethodParameter,
        mavContainer: ModelAndViewContainer?,
        webRequest: NativeWebRequest,
        binderFactory: WebDataBinderFactory?,
    ): CollectorClient {
        val token = tokenService.authenticate(webRequest.getHeader(HEADER))
        return CollectorClient(token.id, token.name)
    }

    companion object {
        const val HEADER = "X-Collector-Token"
    }
}
