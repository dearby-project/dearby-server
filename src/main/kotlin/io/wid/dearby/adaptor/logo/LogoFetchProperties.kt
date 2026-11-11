package io.wid.dearby.adaptor.logo

import org.springframework.boot.context.properties.ConfigurationProperties

// 로고 자동 받기 실행 인자(--dearby.logo-fetch.*, README "로고 자동 받기"). run이 true일 때만 작업이 켜진다.
// contact는 User-Agent에 넣는 연락처(사이트 운영자가 문의할 곳, 사용자가 정한다)이고 비면 작업이 뜨지 않는다.
// originOverride는 로컬 확인용이다: https://{호스트}{경로}를 {originOverride}/{호스트}{경로}로 보내고 사설 주소 막기를 끈다(local 프로필에서만)
@ConfigurationProperties("dearby.logo-fetch")
data class LogoFetchProperties(
    val run: Boolean = false,
    val contact: String = "",
    val limit: Int = 100,
    val kind: String? = null,
    val retryAfterDays: Long? = null,
    val skipUpload: Boolean = false,
    val parallelism: Int = 8,
    val originOverride: String? = null,
)
