package io.wid.dearby.domain.project

import java.time.OffsetDateTime

// 스토어 공개 정보(AppLinkResolver.lookup이 찾아 application이 넘긴다). 관련 앱을 이 정보로 만든다(RelatedApp.fromListing).
// App Store 공개 조회는 출시된 앱만 찾으므로 그 결과는 released가 true다.
// firstReleasedAt은 스토어에 처음 출시한 시각이다. 미리 보기에만 싣고 관련 앱에는 저장하지 않는다(폼이 작업 기간을 제안할 때의 근거)
data class AppListing(
    val name: String,
    val iconUrl: String?,
    val developer: String?,
    val released: Boolean,
    val firstReleasedAt: OffsetDateTime? = null,
)
