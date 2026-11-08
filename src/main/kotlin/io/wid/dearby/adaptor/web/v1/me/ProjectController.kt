package io.wid.dearby.adaptor.web.v1.me

import io.wid.dearby.application.project.ProjectService
import io.wid.dearby.application.project.RelatedAppPreview
import io.wid.dearby.domain.project.AppLinkType
import io.wid.dearby.domain.project.AppPlatform
import io.wid.dearby.domain.project.AppSource
import io.wid.dearby.domain.project.GitHubRepository
import io.wid.dearby.domain.project.Project
import io.wid.dearby.domain.project.RelatedApp
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.time.YearMonth
import java.util.UUID

// 내 프로젝트(docs/api/project.md). 로그인 필요(@RolesAllowed USER). 다른 사람에게 보이기는 명함 도메인이 생긴 뒤에 붙인다.
// 다른 사용자의 프로젝트는 없는 것과 같아 404다. 모르는 projectId 모양은 400(ApiExceptionHandler)
@RestController
@RequestMapping("/v1/me/projects")
class ProjectController(private val projectService: ProjectService) {

    @RolesAllowed(UserRole.Name.USER)
    @GetMapping
    fun list(@AuthenticationPrincipal jwt: Jwt) =
        ProjectListResponse(projectService.list(jwt.userId()).map(ProjectResponse::from))

    // 201과 만든 프로젝트. 목록 맨 뒤에 둔다
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping
    fun create(
        @AuthenticationPrincipal jwt: Jwt,
        @Valid @RequestBody request: ProjectRequest,
    ): ResponseEntity<ProjectResponse> {
        val project = projectService.create(jwt.userId(), request.toForm())
        return ResponseEntity.created(URI.create("/v1/me/projects/${project.id}")).body(ProjectResponse.from(project))
    }

    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/{projectId}")
    fun get(@AuthenticationPrincipal jwt: Jwt, @PathVariable("projectId") projectId: UUID) =
        ProjectResponse.from(projectService.find(jwt.userId(), projectId))

    // 폼 하나를 통째로 저장한다(시안의 프로젝트 폼). 200과 바뀐 프로젝트
    @RolesAllowed(UserRole.Name.USER)
    @PutMapping("/{projectId}")
    fun update(
        @AuthenticationPrincipal jwt: Jwt,
        @PathVariable("projectId") projectId: UUID,
        @Valid @RequestBody request: ProjectRequest,
    ) = ProjectResponse.from(projectService.update(jwt.userId(), projectId, request.toForm()))

    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/{projectId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@AuthenticationPrincipal jwt: Jwt, @PathVariable("projectId") projectId: UUID) =
        projectService.delete(jwt.userId(), projectId)

    // 폼의 앱 추가에서 저장 전에 링크를 읽어 본다. App Store는 이름·아이콘·개발자를 채우고, 다른 종류는 종류·주소만 준다
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/related-apps/preview")
    fun previewRelatedApp(@Valid @RequestBody request: RelatedAppPreviewRequest) =
        RelatedAppResponse.from(projectService.previewRelatedApp(request.url))
}

data class ProjectListResponse(val items: List<ProjectResponse>)

data class ProjectResponse(
    val id: UUID,
    val name: String,
    val from: YearMonth,
    val to: YearMonth?,
    val relatedApps: List<RelatedAppResponse>,
    val gitHubRepositories: List<GitHubRepository>,
) {
    companion object {
        fun from(project: Project) = ProjectResponse(
            id = project.id,
            name = project.name,
            from = project.from,
            to = project.to,
            relatedApps = project.relatedApps.map(RelatedAppResponse::from),
            gitHubRepositories = project.gitHubRepositories,
        )
    }
}

// 저장한 관련 앱과 미리 보기가 같은 모양이다. 미리 보기에서 Google Play·웹은 name·iconUrl·developer·released가 null이다.
// released: App Store에서 조회되면 true(출시), 알 수 없으면 null. appSource LINK는 화면의 직접 입력이다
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
