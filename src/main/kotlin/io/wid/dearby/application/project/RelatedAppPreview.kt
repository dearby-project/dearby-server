package io.wid.dearby.application.project

import io.wid.dearby.domain.project.AppLinkType
import io.wid.dearby.domain.project.AppListing
import io.wid.dearby.domain.project.AppSource

// 저장 전에 읽어 본 관련 앱 링크: 종류, 저장할 주소, 공개 조회 결과(App Store에서 찾았을 때만, 아니면 null). 링크로 넣을 앱이라 직접 입력이다
data class RelatedAppPreview(val appLinkType: AppLinkType, val url: String, val appListing: AppListing?) {
    val appSource: AppSource get() = AppSource.LINK
}
