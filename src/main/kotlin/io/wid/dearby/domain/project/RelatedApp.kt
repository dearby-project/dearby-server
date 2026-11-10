package io.wid.dearby.domain.project

import io.wid.dearby.domain.InvalidInputException

// 프로젝트의 관련 앱 하나(2026-11-09 사용자 결정: 1단계는 링크로만 넣는다). 플랫폼은 링크 종류가 정한다.
// App Store는 공개 조회로 이름·아이콘 주소·개발자를 채우고 조회되면 출시(released true)다(fromListing). 아이콘은 원격 주소다(복사 저장은 하지 않는다).
// 사용자가 올린 아이콘(#130)은 withIcon으로 넣고 그 공개 주소를 같은 칸에 둔다.
// Google Play·웹과 App Store에서 찾지 못한 앱(출시 전·다른 나라 전용, 2026-11-09 사용자 결정 #26)은 사용자가 넣은 이름만 있고
// 출시 여부는 알 수 없어 released가 null이다(fromName).
// 넣은 방법(appSource)은 application이 확인 기록을 찾아 넘긴다: 콘솔 목록에 있던 앱은 그 콘솔, 아니면 직접 입력(LINK)이다(#82).
// 만들기는 두 메서드로 하고 조회는 application이 해서 결과를 넘긴다(2026-11-09 사용자 결정 #35)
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
    init {
        // 이름 규칙은 여기 한 곳이라 copy로도 피하지 못한다(fromName은 빠진 이름을 빈 값으로 넘겨 여기서 거절된다)
        if (name.isBlank()) throw InvalidInputException("앱 이름을 넣어 주세요: $url")
    }

    // 아이콘을 바꾼 앱(#130): 사용자가 올린 아이콘의 공개 주소, 저장해 둔 아이콘, 없음(null). 올린 아이콘이 App Store 아이콘보다 먼저다
    fun withIcon(iconUrl: String?) = copy(iconUrl = iconUrl)

    companion object {
        // project_related_apps의 칸 길이
        const val MAX_URL_LENGTH = 1000
        const val MAX_NAME_LENGTH = 200

        // 스토어 공개 정보로 채운 앱(App Store에서 찾은 앱). 사용자가 넣은 이름은 쓰지 않는다
        fun fromListing(appLinkType: AppLinkType, url: String, appListing: AppListing, appSource: AppSource) =
            RelatedApp(
                appLinkType = appLinkType,
                appPlatform = appLinkType.appPlatform,
                url = url,
                name = appListing.name,
                iconUrl = appListing.iconUrl,
                developer = appListing.developer,
                released = appListing.released,
                appSource = appSource,
            )

        /**
         * 공개 정보 없이 사용자가 넣은 이름만 있는 앱(Google Play·웹, App Store에서 찾지 못한 앱). 출시 여부는 알 수 없어 released가 null이다.
         * @throws InvalidInputException 이름이 없을 때
         */
        @Throws(InvalidInputException::class)
        fun fromName(appLinkType: AppLinkType, url: String, name: String?, appSource: AppSource) = RelatedApp(
            appLinkType = appLinkType,
            appPlatform = appLinkType.appPlatform,
            url = url,
            name = name.orEmpty(),
            iconUrl = null,
            developer = null,
            released = null,
            appSource = appSource,
        )
    }
}
