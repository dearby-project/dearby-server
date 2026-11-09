package io.wid.dearby.domain.project

// 스토어 공개 정보(AppLinkResolver.lookup이 찾아 application이 넘긴다). 관련 앱을 이 정보로 만든다(RelatedApp.fromListing).
// App Store 공개 조회는 출시된 앱만 찾으므로 그 결과는 released가 true다
data class AppListing(val name: String, val iconUrl: String?, val developer: String?, val released: Boolean)
