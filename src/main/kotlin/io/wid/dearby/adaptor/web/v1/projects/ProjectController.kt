package io.wid.dearby.adaptor.web.v1.projects

import io.wid.dearby.adaptor.web.userId
import io.wid.dearby.adaptor.web.v1.relatedapps.RelatedAppResponse
import io.wid.dearby.application.project.ProjectService
import io.wid.dearby.domain.project.GitHubRepository
import io.wid.dearby.domain.project.Project
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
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
import java.time.YearMonth
import java.util.UUID

// 프로젝트(docs/api/project.md). 로그인 필요(@RolesAllowed USER). 다른 사람에게 보이기는 명함 도메인이 생긴 뒤에 붙인다.
// 내 목록은 /projects/me(토큰의 사용자), 하나는 /projects/{projectId}다. 문자 그대로의 /me가 /{projectId}보다 먼저 맞는다.
// 없는 프로젝트는 404, 다른 사용자의 프로젝트는 403이다(ProjectService가 정한다). 모르는 projectId 모양은 400(ApiExceptionHandler)
@RestController
@RequestMapping("/v1/projects")
class ProjectController(private val projectService: ProjectService) {

    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/me")
    fun list(@AuthenticationPrincipal jwt: Jwt) =
        ProjectListResponse(projectService.list(jwt.userId()).map(ProjectResponse::from))

    // 201과 만든 프로젝트. 주인은 토큰의 사용자이고 그 사용자의 목록 맨 뒤에 둔다
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody request: ProjectRequest) =
        ProjectResponse.from(projectService.create(jwt.userId(), request.toDraft()))

    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/{projectId}")
    fun get(@AuthenticationPrincipal jwt: Jwt, @PathVariable("projectId") projectId: UUID) =
        ProjectResponse.from(projectService.get(jwt.userId(), projectId))

    // 폼 하나를 통째로 저장한다(시안의 프로젝트 폼). 200과 바뀐 프로젝트
    @RolesAllowed(UserRole.Name.USER)
    @PutMapping("/{projectId}")
    fun update(
        @AuthenticationPrincipal jwt: Jwt,
        @PathVariable("projectId") projectId: UUID,
        @Valid @RequestBody request: ProjectRequest,
    ) = ProjectResponse.from(projectService.update(jwt.userId(), projectId, request.toDraft()))

    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/{projectId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@AuthenticationPrincipal jwt: Jwt, @PathVariable("projectId") projectId: UUID) =
        projectService.delete(jwt.userId(), projectId)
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
