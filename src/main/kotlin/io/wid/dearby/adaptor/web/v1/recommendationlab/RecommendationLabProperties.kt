package io.wid.dearby.adaptor.web.v1.recommendationlab

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 추천 실험실(docs/api/recommendation.md "추천 시뮬레이션", application.yaml dearby.recommendation-lab).
 * allowedOrigins는 실험실 · 그 선택지의 공개 읽기 경로에만 여는 CORS 출처(쉼표 구분, `http://localhost:*` 같은 무늬도 받는다. 기본은 데모의
 * GitHub Pages 주소 하나). ratePerMinute는 요청 주소마다 1분에 부를 수 있는 시뮬레이션 수, totalRatePerMinute는 모든 요청 주소를 합친 수
 * (요청 주소를 가르지 못하는 프록시 뒤에서도 서버를 지킨다), readRatePerMinute는 요청 주소마다 1분에 부를 수 있는 기본값 · 선택지 읽기 수다
 */
@ConfigurationProperties("dearby.recommendation-lab")
data class RecommendationLabProperties(
    val allowedOrigins: List<String> = listOf("https://fixabley.github.io"),
    val ratePerMinute: Int = 20,
    val totalRatePerMinute: Int = 120,
    val readRatePerMinute: Int = 60,
)
