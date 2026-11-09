package io.wid.dearby.adaptor.web.v1.relatedapps

import io.wid.dearby.application.project.ProjectService
import io.wid.dearby.application.project.RelatedAppPreview
import io.wid.dearby.domain.project.AppLinkType
import io.wid.dearby.domain.project.AppPlatform
import io.wid.dearby.domain.project.AppSource
import io.wid.dearby.domain.project.RelatedApp
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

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
        RelatedAppResponse.from(projectService.previewRelatedApp(url))
}

// 저장한 관련 앱(프로젝트 응답의 relatedApps)과 미리 보기가 같은 모양이다. 미리 보기에서 Google Play·웹과 App Store에서 찾지 못한 앱은
// name·iconUrl·developer·released가 null이다. released: App Store에서 조회되면 true(출시), 알 수 없으면 null. appSource LINK는 화면의 직접 입력이다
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

        fun from(relatedAppPreview: RelatedAppPreview) = RelatedAppResponse(
            appLinkType = relatedAppPreview.appLinkType,
            appPlatform = relatedAppPreview.appLinkType.appPlatform,
            url = relatedAppPreview.url,
            name = relatedAppPreview.appListing?.name,
            iconUrl = relatedAppPreview.appListing?.iconUrl,
            developer = relatedAppPreview.appListing?.developer,
            released = relatedAppPreview.appListing?.released,
            appSource = relatedAppPreview.appSource,
        )
    }
}
