package io.wid.dearby.adaptor.web.v1.me

import io.wid.dearby.application.project.ProjectDraft
import io.wid.dearby.application.project.RelatedAppLink
import io.wid.dearby.domain.project.GitHubRepository
import io.wid.dearby.domain.project.Project
import io.wid.dearby.domain.project.RelatedApp
import io.wid.dearby.domain.project.RepositoryRole
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.YearMonth

// 프로젝트 만들기·고치기 본문(docs/api/project.md). 고치기도 같은 모양을 통째로 보낸다(빠진 관련 앱·저장소는 지운다).
// 핸들러는 @Valid로 형식만 보고 ProjectDraft로 바꿔 넘긴다. from·to는 "2025-03" 모양의 연·월이고 to가 없으면 진행 중이다
data class ProjectRequest(
    @field:NotBlank @field:Size(max = Project.MAX_NAME_LENGTH) val name: String,
    val from: YearMonth,
    val to: YearMonth? = null,
    @field:Valid @field:Size(max = Project.MAX_RELATED_APP_COUNT)
    val relatedApps: List<RelatedAppRequest> = emptyList(),
    @field:Valid @field:Size(max = Project.MAX_GITHUB_REPOSITORY_COUNT)
    val gitHubRepositories: List<GitHubRepositoryRequest> = emptyList(),
) {
    fun toDraft() = ProjectDraft(
        name = name.trim(),
        from = from,
        to = to,
        relatedAppLinks = relatedApps.map { RelatedAppLink(it.url, it.name?.trim()?.ifEmpty { null }) },
        gitHubRepositories = gitHubRepositories.map { GitHubRepository(it.fullName, it.repositoryRole) },
    )
}

// url: App Store·Google Play·웹 서비스 주소. name: Google Play·웹은 필수, App Store는 공개 조회한 이름을 쓰므로 보지 않는다
data class RelatedAppRequest(
    @field:NotBlank @field:Size(max = RelatedApp.MAX_URL_LENGTH) val url: String,
    @field:Size(max = RelatedApp.MAX_NAME_LENGTH) val name: String? = null,
)

// fullName: 소유자/저장소. repositoryRole: 사용자가 고른 내 역할(OWNER·CONTRIBUTOR)
data class GitHubRepositoryRequest(
    @field:Pattern(regexp = GitHubRepository.FULL_NAME_PATTERN) val fullName: String,
    val repositoryRole: RepositoryRole,
)

data class RelatedAppPreviewRequest(@field:NotBlank @field:Size(max = RelatedApp.MAX_URL_LENGTH) val url: String)
