package io.wid.dearby.domain.project

// 프로젝트의 관련 앱 하나(2026-11-09 사용자 결정: 1단계는 링크로만 넣는다). 플랫폼은 링크 종류가 정한다.
// App Store는 공개 조회로 이름·아이콘 주소·개발자를 채우고 조회되면 출시(released true)다. 아이콘은 원격 주소다(복사 저장은 2단계).
// Google Play·웹은 사용자가 넣은 이름만 있고 출시 여부는 알 수 없어 released가 null이다. 링크로 넣은 앱은 모두 직접 입력(LINK)이다
data class RelatedApp(
    val appLinkType: AppLinkType,
    val appPlatform: AppPlatform,
    val url: String, // 저장할 모양으로 바꾼 주소(AppLinkResolver.normalize). 프로젝트 안에서 같은 앱인지 이 값으로 본다
    val name: String,
    val iconUrl: String?,
    val developer: String?,
    val released: Boolean?,
    val appSource: AppSource,
) {
    companion object {
        // project_related_apps의 칸 길이
        const val MAX_URL_LENGTH = 1000
        const val MAX_NAME_LENGTH = 200
    }
}
