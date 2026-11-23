package io.wid.dearby.adaptor.web

import io.wid.dearby.adaptor.web.v1.collection.CollectorClientArgumentResolver
import io.wid.dearby.application.collection.CollectorTokenService
import org.springframework.context.annotation.Configuration
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

// MVC 설정: 컨트롤러가 로그인한 사용자를 User 인자로 받게 UserArgumentResolver를 등록한다.
// 수집 배치(서비스 토큰)는 CollectorClient 인자로 받는다(docs/api/collection.md "서비스 토큰")
@Configuration
class WebConfig(private val collectorTokenService: CollectorTokenService) : WebMvcConfigurer {

    override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
        resolvers.add(UserArgumentResolver())
        resolvers.add(CollectorClientArgumentResolver(collectorTokenService))
    }
}
