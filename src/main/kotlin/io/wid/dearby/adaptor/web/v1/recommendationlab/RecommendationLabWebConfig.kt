package io.wid.dearby.adaptor.web.v1.recommendationlab

import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.web.servlet.config.annotation.CorsRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/**
 * 추천 실험실의 CORS(docs/api/recommendation.md "추천 시뮬레이션" › "CORS"). 데모(정적 웹 페이지, GitHub Pages)가 브라우저에서 부르는 경로에만
 * 설정한 출처(dearby.recommendation-lab.allowed-origins)를 연다: 실험실 경로와 선택지의 공개 읽기(분야 · 직무 분류, GET만).
 * 다른 경로의 CORS는 그대로다(설정이 없어 교차 출처 요청을 받지 않는다). 자격 증명(쿠키 · Authorization)은 허용하지 않는다.
 * 사전 요청(OPTIONS)은 MVC가 핸들러 전에 답하고, 보안 설정은 모든 요청을 필터에서 통과시키므로 막히지 않는다(Bearer가 없다)
 */
@Configuration
@EnableConfigurationProperties(RecommendationLabProperties::class)
class RecommendationLabWebConfig(private val properties: RecommendationLabProperties) : WebMvcConfigurer {

    override fun addCorsMappings(registry: CorsRegistry) {
        val origins = properties.allowedOrigins.map { it.trim() }.filter { it.isNotEmpty() }
        if (origins.isEmpty()) return
        fun allow(path: String, vararg methods: HttpMethod) {
            registry.addMapping(path)
                .allowedOriginPatterns(*origins.toTypedArray())
                .allowedMethods(*methods.map { it.name() }.toTypedArray())
                .allowedHeaders("Content-Type")
                .exposedHeaders("Retry-After")
                .allowCredentials(false)
                .maxAge(MAX_AGE_SECONDS)
        }
        allow("/v1/lab/recommendation/**", HttpMethod.GET, HttpMethod.POST)
        allow("/v1/fields", HttpMethod.GET)
        allow("/v1/job-categories", HttpMethod.GET)
    }

    private companion object {
        const val MAX_AGE_SECONDS = 600L
    }
}
