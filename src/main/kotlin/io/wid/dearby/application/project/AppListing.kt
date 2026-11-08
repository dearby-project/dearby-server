package io.wid.dearby.application.project

// 스토어 공개 정보로 채운 관련 앱 정보(AppLinkResolver.lookup). App Store 공개 조회는 출시된 앱만 찾으므로 그 결과는 released가 true다
data class AppListing(val name: String, val iconUrl: String?, val developer: String?, val released: Boolean)
