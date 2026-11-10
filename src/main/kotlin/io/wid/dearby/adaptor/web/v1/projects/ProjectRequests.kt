package io.wid.dearby.adaptor.web.v1.projects

import io.wid.dearby.application.project.ProjectDraft
import io.wid.dearby.application.project.RelatedAppLink
import io.wid.dearby.application.upload.FileChange
import io.wid.dearby.domain.project.GitHubRepository
import io.wid.dearby.domain.project.Project
import io.wid.dearby.domain.project.RelatedApp
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.YearMonth
import java.util.Optional
import java.util.UUID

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
        relatedAppLinks = relatedApps.map { RelatedAppLink(it.url, it.name?.trim()?.ifEmpty { null }, it.icon()) },
        gitHubRepositories = gitHubRepositories.map { GitHubRepository(it.fullName) },
    )
}

// url: App Store·Google Play·웹 서비스 주소. name: Google Play·웹과 App Store에서 찾지 못한 앱은 필수,
// App Store에서 찾은 앱은 공개 조회한 이름을 쓰므로 보지 않는다.
// iconUploadId(#130): 빼면 아이콘을 그대로(저장된 앱이면 저장한 아이콘, 새 앱이면 App Store 아이콘이나 없음), null이면 아이콘을 지우고,
// APP_ICON 용도로 올린 업로드 id면 그 아이콘으로 바꾼다(App Store 아이콘보다 먼저). 응답의 iconUrl은 읽지 않는다
data class RelatedAppRequest(
    @field:NotBlank @field:Size(max = RelatedApp.MAX_URL_LENGTH) val url: String,
    @field:Size(max = RelatedApp.MAX_NAME_LENGTH) val name: String? = null,
    val iconUploadId: Optional<UUID>? = null,
) {
    fun icon(): FileChange? = iconUploadId?.let { it.map<FileChange>(FileChange::Attach).orElse(FileChange.Remove) }
}

// fullName: 소유자/저장소. 역할(repositoryRole)은 받지 않는다: 서버가 정하므로 보내도 읽지 않는다(모르는 값이어도 400이 아니다)
data class GitHubRepositoryRequest(@field:Pattern(regexp = GitHubRepository.FULL_NAME_PATTERN) val fullName: String)
