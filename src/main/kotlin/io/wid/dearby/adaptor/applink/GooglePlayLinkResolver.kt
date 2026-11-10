package io.wid.dearby.adaptor.applink

import io.wid.dearby.application.project.required.AppLinkResolver
import io.wid.dearby.application.project.required.ConsoleItem
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.project.AppLinkType
import io.wid.dearby.domain.project.AppListing
import io.wid.dearby.domain.project.AppSource
import org.springframework.stereotype.Component
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI

// Google Play 링크: play.google.com/store/apps/details?id={패키지}만 받고 패키지 외의 값(hl·gl 등)은 버린다.
// 공개 메타데이터를 읽는 방법을 아직 확인하지 않아 조회하지 않는다(2026-11-09 사용자 결정: 링크·이름만 저장, 이름은 사용자가 넣는다)
@Component
class GooglePlayLinkResolver : AppLinkResolver {

    override val appLinkType = AppLinkType.GOOGLE_PLAY

    override fun normalize(uri: URI): String {
        val packageName = UriComponentsBuilder.fromUri(uri).build().queryParams.getFirst("id")
            ?.takeIf { uri.path == DETAILS_PATH && PACKAGE_NAME.matches(it) }
            ?: throw InvalidInputException(
                "Google Play 앱 주소가 아닙니다(play.google.com/store/apps/details?id=패키지 이름)",
                "Google Play URL without package id",
            )
        return storeUrl(packageName)
    }

    override fun lookup(url: String): AppListing? = null

    // Play Console 목록의 키는 패키지 이름이다(저장하는 주소의 id)
    override fun consoleItem(url: String) = ConsoleItem(AppSource.PLAY_CONSOLE, url.substringAfter("$DETAILS_PATH?id="))

    companion object {
        private const val STORE_URL = "https://play.google.com"
        private const val DETAILS_PATH = "/store/apps/details"

        // Android 패키지 이름: 점으로 나뉜 두 마디 이상, 마디는 영문으로 시작하고 영문·숫자·_
        val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

        // 저장하는 모양의 스토어 주소. Play Console에서 불러온 앱(GooglePlayConsoleClient)도 같은 주소를 쓴다
        fun storeUrl(packageName: String) = "$STORE_URL$DETAILS_PATH?id=$packageName"
    }
}
