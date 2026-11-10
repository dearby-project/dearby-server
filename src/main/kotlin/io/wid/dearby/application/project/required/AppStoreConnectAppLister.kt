package io.wid.dearby.application.project.required

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UnprocessableException
import io.wid.dearby.domain.UpstreamFailedException

// App Store Connect 앱 목록(docs/api/project.md "App Store Connect에서 불러오기", #80). 구현은 adaptor/applink
interface AppStoreConnectAppLister {

    /**
     * 사용자의 브라우저·기기가 .p8 키로 서명한 App Store Connect용 JWT로 그 키가 볼 수 있는 앱의 첫 쪽을 읽는다.
     * JWT는 이 호출에만 쓰고 저장하지 않는다. 앱 목록 조회로 좁히지 않은 JWT는 Apple을 부르기 전에 거절한다.
     * @throws InvalidInputException JWT가 받는 모양이 아닐 때(APP_STORE_CONNECT_TOKEN_INVALID)
     * @throws UnprocessableException Apple이 그 JWT를 받지 않았을 때(APP_STORE_CONNECT_TOKEN_REJECTED)
     * @throws TooManyRequestsException Apple의 호출 한도에 걸렸을 때(APP_STORE_CONNECT_RATE_LIMITED)
     * @throws UpstreamFailedException Apple이 응답하지 않거나 예상하지 못한 오류를 냈을 때
     */
    @Throws(
        InvalidInputException::class,
        UnprocessableException::class,
        TooManyRequestsException::class,
        UpstreamFailedException::class,
    )
    fun list(token: String): AppStoreConnectApps

    companion object {
        // Apple의 호출 한도와 우리 쪽 횟수 제한(ProjectService)이 함께 쓰는 code
        const val RATE_LIMITED = "APP_STORE_CONNECT_RATE_LIMITED"
    }
}

// App Store Connect의 앱 하나: 앱 번호(Apple ID), 번들 ID, App Store Connect에 적힌 앱 이름(비어 있으면 null), 프로젝트에 저장할 스토어 주소
data class AppStoreConnectApp(val appId: String, val bundleId: String?, val name: String?, val url: String)

// 첫 쪽(200개까지)의 앱과, Apple에 다음 쪽이 더 있는지(truncated)
data class AppStoreConnectApps(val items: List<AppStoreConnectApp>, val truncated: Boolean)
