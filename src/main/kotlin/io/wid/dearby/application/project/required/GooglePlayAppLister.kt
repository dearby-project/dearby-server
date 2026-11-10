package io.wid.dearby.application.project.required

import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UpstreamFailedException

// Play Console 앱 목록(docs/api/project.md "Play Console에서 불러오기", #39). 구현은 adaptor/applink
interface GooglePlayAppLister {

    /**
     * 클라이언트가 구글 인가(범위 playdeveloperreporting)로 받은 code를 구글 토큰으로 바꾸고, 그 사용자가 Play Console에서
     * 접근할 수 있는 앱을 모두 읽는다. 구글 토큰은 이 호출에만 쓰고 저장하지 않는다. 꺼져 있으면 구글을 부르기 전에 끝낸다.
     * @throws ServiceUnavailableException 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws InvalidInputException 허용하지 않은 redirectUri일 때, code가 틀렸거나 만료됐거나 이미 썼을 때(GOOGLE_PLAY_CODE_INVALID),
     * 사용자가 Play Console 범위를 허용하지 않았을 때(GOOGLE_PLAY_SCOPE_MISSING)
     * @throws ForbiddenException 그 구글 계정에 Play Console 접근 권한이 없을 때(GOOGLE_PLAY_ACCESS_DENIED)
     * @throws TooManyRequestsException 구글의 호출 한도에 걸렸을 때(GOOGLE_PLAY_RATE_LIMITED)
     * @throws UpstreamFailedException 구글이 응답하지 않거나 예상하지 못한 오류를 냈을 때
     */
    @Throws(
        ServiceUnavailableException::class,
        InvalidInputException::class,
        ForbiddenException::class,
        TooManyRequestsException::class,
        UpstreamFailedException::class,
    )
    fun list(googlePlayAuthorization: GooglePlayAuthorization): List<GooglePlayApp>

    companion object {
        // 구글의 호출 한도와 우리 쪽 횟수 제한(ProjectService)이 함께 쓰는 code
        const val RATE_LIMITED = "GOOGLE_PLAY_RATE_LIMITED"
    }
}

// 클라이언트가 구글 인가로 받은 값: 인가 code와, 웹이면 인가를 연 페이지의 origin(구글 웹 팝업 방식의 redirect_uri). 앱(iOS·Android)은 null
data class GooglePlayAuthorization(val code: String, val redirectUri: String?)

// Play Console의 앱 하나: 패키지 이름, Play Console에 적힌 앱 이름(비어 있으면 null), 프로젝트에 저장할 스토어 주소
data class GooglePlayApp(val packageName: String, val name: String?, val url: String)
