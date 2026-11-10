package io.wid.dearby.adaptor.web.v1.relatedapps

import io.wid.dearby.application.project.ProjectService
import io.wid.dearby.application.project.RelatedAppPreview
import io.wid.dearby.application.project.required.AppStoreConnectApp
import io.wid.dearby.application.project.required.AppStoreConnectApps
import io.wid.dearby.application.project.required.GooglePlayApp
import io.wid.dearby.application.project.required.GooglePlayAuthorization
import io.wid.dearby.domain.project.AppLinkType
import io.wid.dearby.domain.project.AppPlatform
import io.wid.dearby.domain.project.AppSource
import io.wid.dearby.domain.project.RelatedApp
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime

// 관련 앱 링크 미리 보기(docs/api/project.md "미리 보기"): 프로젝트 폼의 앱 추가에서 저장 전에 링크를 읽어 본다. 로그인 필요(@RolesAllowed USER).
// 저장하지 않는 조회라 GET이고, 프로젝트를 읽거나 쓰지 않아 /v1/projects 밖에 둔다
@RestController
@RequestMapping("/v1/related-apps")
class RelatedAppController(private val projectService: ProjectService) {

    // App Store에서 찾으면 이름·아이콘·개발자를 채우고, 찾지 못했거나 다른 종류면 종류·주소만 준다(200).
    // 빈 url·틀린 주소·너무 긴 주소는 ProjectService가 400으로 거절한다.
    // url을 빼면 빈 값으로 받는다: 빠진 쿼리는 Spring 기본 오류 본문이 되어 ProblemDetail로 나가지 않는다
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/preview")
    fun preview(@RequestParam("url", defaultValue = "") url: String) =
        RelatedAppPreviewResponse.from(projectService.previewRelatedApp(url))

    // Play Console의 내 앱 목록(docs/api/project.md "Play Console에서 불러오기", #39). 조회지만 인가 code를 주소에 싣지 않으려고
    // POST 본문으로 받는다(주소는 기록에 남는다). code는 한 번만 쓸 수 있어 쪽을 나누지 않고 한 번에 모두 준다.
    // 돌려준 앱의 패키지 이름은 확인 기록으로 남는다(#82, App Store Connect는 앱 번호)
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/google-play")
    fun listGooglePlayApps(@Valid @RequestBody request: GooglePlayAppsRequest, user: User) = GooglePlayAppsResponse(
        projectService.listGooglePlayApps(user.id, request.toAuthorization()).map(GooglePlayAppResponse::from),
    )

    // App Store Connect의 내 앱 목록(docs/api/project.md "App Store Connect에서 불러오기", #80). 사용자의 브라우저·기기가 .p8 키로 서명한
    // JWT를 본문으로 받아 Apple을 한 번 부른다(첫 쪽만). 키는 서버에 오지 않고 JWT는 저장하지 않는다
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/app-store-connect")
    fun listAppStoreConnectApps(@Valid @RequestBody request: AppStoreConnectAppsRequest, user: User) =
        AppStoreConnectAppsResponse.from(projectService.listAppStoreConnectApps(user.id, request.token))
}

// App Store Connect용 ES256 JWT(scope를 앱 목록 조회로 좁힌 것). data class가 아니다: toString에 JWT가 실리지 않게 한다
class AppStoreConnectAppsRequest(@field:NotBlank @field:Size(max = 4096) val token: String)

// truncated: Apple에 다음 쪽이 더 있다(첫 쪽 200개만 준다)
data class AppStoreConnectAppsResponse(val items: List<AppStoreConnectAppResponse>, val truncated: Boolean) {
    companion object {
        fun from(appStoreConnectApps: AppStoreConnectApps) = AppStoreConnectAppsResponse(
            appStoreConnectApps.items.map(AppStoreConnectAppResponse::from),
            appStoreConnectApps.truncated,
        )
    }
}

// url과 name을 프로젝트 본문의 relatedApps에 그대로 넣는다. 출시 전이라 공개 조회되지 않는 앱은 그 name으로 저장된다
data class AppStoreConnectAppResponse(val appId: String, val bundleId: String?, val name: String?, val url: String) {
    companion object {
        fun from(appStoreConnectApp: AppStoreConnectApp) = AppStoreConnectAppResponse(
            appStoreConnectApp.appId,
            appStoreConnectApp.bundleId,
            appStoreConnectApp.name,
            appStoreConnectApp.url,
        )
    }
}

// 구글 인가(범위 playdeveloperreporting)로 받은 code. redirectUri는 웹만 보낸다: 인가 팝업을 연 페이지의 origin(GOOGLE_PLAY_REDIRECT_URIS 중 하나)
data class GooglePlayAppsRequest(
    @field:NotBlank @field:Size(max = 512) val code: String,
    @field:Size(max = 500) val redirectUri: String? = null,
) {
    fun toAuthorization() = GooglePlayAuthorization(code, redirectUri)
}

data class GooglePlayAppsResponse(val items: List<GooglePlayAppResponse>)

// url과 name을 프로젝트 본문의 relatedApps에 그대로 넣는다. name이 null이면(Play Console에 제목이 없다) 폼이 이름을 받는다
data class GooglePlayAppResponse(val packageName: String, val name: String?, val url: String) {
    companion object {
        fun from(googlePlayApp: GooglePlayApp) =
            GooglePlayAppResponse(googlePlayApp.packageName, googlePlayApp.name, googlePlayApp.url)
    }
}

// 저장한 관련 앱(프로젝트 응답의 relatedApps). released: App Store에서 조회되면 true(출시), 알 수 없으면 null.
// appSource LINK는 화면의 직접 입력이고 PLAY_CONSOLE·APP_STORE_CONNECT는 서버가 그 콘솔 목록에서 확인한 앱이다(#82)
data class RelatedAppResponse(
    val appLinkType: AppLinkType,
    val appPlatform: AppPlatform,
    val url: String,
    val name: String?,
    val iconUrl: String?,
    val developer: String?,
    val released: Boolean?,
    val appSource: AppSource,
) {
    companion object {
        fun from(relatedApp: RelatedApp) = RelatedAppResponse(
            appLinkType = relatedApp.appLinkType,
            appPlatform = relatedApp.appPlatform,
            url = relatedApp.url,
            name = relatedApp.name,
            iconUrl = relatedApp.iconUrl,
            developer = relatedApp.developer,
            released = relatedApp.released,
            appSource = relatedApp.appSource,
        )
    }
}

// 미리 보기: 관련 앱과 같은 칸에 firstReleasedAt(App Store에 처음 출시한 시각, 그 밖은 null)이 더 온다.
// 폼이 작업 기간을 제안할 때의 근거일 뿐이고 저장하지 않는다
data class RelatedAppPreviewResponse(
    val appLinkType: AppLinkType,
    val appPlatform: AppPlatform,
    val url: String,
    val name: String?,
    val iconUrl: String?,
    val developer: String?,
    val released: Boolean?,
    val appSource: AppSource,
    val firstReleasedAt: OffsetDateTime?,
) {
    companion object {
        fun from(relatedAppPreview: RelatedAppPreview) = RelatedAppPreviewResponse(
            appLinkType = relatedAppPreview.appLinkType,
            appPlatform = relatedAppPreview.appLinkType.appPlatform,
            url = relatedAppPreview.url,
            name = relatedAppPreview.appListing?.name,
            iconUrl = relatedAppPreview.appListing?.iconUrl,
            developer = relatedAppPreview.appListing?.developer,
            released = relatedAppPreview.appListing?.released,
            appSource = relatedAppPreview.appSource,
            firstReleasedAt = relatedAppPreview.appListing?.firstReleasedAt,
        )
    }
}
