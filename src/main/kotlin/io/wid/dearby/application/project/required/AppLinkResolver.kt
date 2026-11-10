package io.wid.dearby.application.project.required

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.project.AppLinkType
import io.wid.dearby.domain.project.AppListing
import io.wid.dearby.domain.project.AppSource
import java.net.URI

// 관련 앱 링크 한 종류(App Store·Google Play·웹)의 처리. 구현은 종류마다 하나씩 adaptor/applink에 있고
// AppLinkResolvers가 종류로 골라 준다(2026-11-09 사용자 결정: 종류가 늘어도 분기가 퍼지지 않게 전략으로 나눈다)
interface AppLinkResolver {

    val appLinkType: AppLinkType

    /**
     * 주소가 이 종류의 모양인지 보고 저장할 모양으로 바꾼다. 네트워크를 쓰지 않는다. 받는 주소는 https이고 호스트가 있다.
     * @throws InvalidInputException 이 종류의 주소 모양이 아닐 때(App Store 주소에 앱 번호가 없다 등)
     */
    @Throws(InvalidInputException::class)
    fun normalize(uri: URI): String

    /**
     * 저장할 모양의 주소(normalize 결과)로 공개 정보(이름·아이콘·개발자)를 조회한다.
     * 공개 정보를 읽지 않는 종류이거나 스토어에서 앱을 찾지 못하면 null이다(사용자가 이름을 넣는다).
     * @throws UpstreamFailedException 조회가 시간 초과·실패했을 때
     */
    @Throws(UpstreamFailedException::class)
    fun lookup(url: String): AppListing?

    // 저장할 모양의 주소(normalize 결과)가 가리키는 앱을 콘솔 목록에서 찾을 때의 콘솔과 항목 키(확인 기록, #82).
    // 불러오는 콘솔이 없는 종류는 null이다
    fun consoleItem(url: String): ConsoleItem? = null
}

// 콘솔 목록의 앱 하나를 가리키는 값: 어느 콘솔인지(LINK가 아닌 값)와 그 목록의 항목 키(Play Console은 패키지 이름, App Store Connect는 앱 번호)
data class ConsoleItem(val appSource: AppSource, val itemKey: String)
