package io.wid.dearby.adaptor.web.v1.sociallinks

import io.wid.dearby.adaptor.web.v1.profiles.SocialLinkBody
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.profile.SocialLinkService
import io.wid.dearby.application.profile.required.GitHubAuthorization
import io.wid.dearby.application.profile.required.GitHubContribution
import io.wid.dearby.application.profile.required.GitHubRepositoryImport
import io.wid.dearby.application.profile.required.GitHubRepositoryPage
import io.wid.dearby.application.profile.required.GitHubRepositorySummary
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.profile.SocialLinkType
import io.wid.dearby.domain.project.GitHubRepository
import io.wid.dearby.domain.project.Project
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime

// 연결 종류의 소셜 링크(docs/api/profile.md "GitHub 연결"). 주소의 종류 이름(github)이 토큰 사용자의 그 소셜 링크를 가리킨다
// (/v1/identities/{provider}와 같은 방식). 사용자 이름을 입력하는 종류는 PATCH /v1/profiles/me의 socialLinks로 고친다.
// 연결·끊기는 GitHub 호출(네트워크)이 있어 SocialLinkService가, 공개 여부는 ProfileService가 맡는다. 로그인 필요(@RolesAllowed USER)
@RestController
@RequestMapping("/v1/social-links")
class SocialLinkController(
    private val socialLinkService: SocialLinkService,
    private val profileService: ProfileService,
) {

    // 성공하면 200과 연결한 소셜 링크(새로 연결하면 비공개). 다른 GitHub 계정이 이미 연결돼 있으면 409 SOCIAL_LINK_ALREADY_CONNECTED
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/github")
    fun connectGitHub(@Valid @RequestBody request: GitHubConnectRequest, user: User) =
        SocialLinkBody.from(socialLinkService.connectGitHub(user.id, request.toAuthorization()))

    // 교환 전 프로필에 보일지 켜고 끈다(#33). 프로필이 없으면 404 PROFILE_NOT_FOUND, 연결돼 있지 않으면 404
    @RolesAllowed(UserRole.Name.USER)
    @PatchMapping("/github")
    fun changeGitHub(@RequestBody request: SocialLinkPatchRequest, user: User) = SocialLinkBody.from(
        profileService.changeSocialLinkVisibility(user.id, SocialLinkType.GITHUB, request.public),
    )

    // 프로필이 없으면 404 PROFILE_NOT_FOUND, 연결돼 있지 않으면 404
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/github")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun disconnectGitHub(user: User) = socialLinkService.disconnectGitHub(user.id)

    // 연결한 GitHub 계정의 공개 저장소(docs/api/profile.md "GitHub 저장소 목록·가져오기", #77). 프로젝트 폼이 골라 넣는다.
    // 연결돼 있지 않으면 404 SOCIAL_LINK_NOT_CONNECTED(프로필이 없으면 404 PROFILE_NOT_FOUND)
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/github/repositories")
    fun listGitHubRepositories(@RequestParam("page", defaultValue = "1") page: Int, user: User) =
        GitHubRepositoriesResponse.from(socialLinkService.listGitHubRepositories(user.id, page))

    // 사용자가 GitHub App에 내어 준 저장소(비공개·조직 저장소 포함, docs/api/profile.md "GitHub 저장소 목록·가져오기", #77).
    // 조회지만 인가 code를 본문으로 받으려고 POST다. GitHub App 설치 화면에서 돌아온 code는 codeVerifier 없이 보낸다. code는 한 번만 쓸 수 있어 쪽을 나누지 않고 한 번에 모두 준다.
    // 목록은 본인에게만 주고, 서버에는 돌려준 저장소의 이름과 owned만 확인 기록으로 남는다(#82, GET도 같다)
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/github/repositories")
    fun importGitHubRepositories(@Valid @RequestBody request: GitHubImportRequest, user: User) =
        GitHubRepositoriesResponse.from(socialLinkService.importGitHubRepositories(user.id, request.toAuthorization()))

    // 고른 저장소마다 연결한 GitHub 계정이 한 커밋 수·이슈 수·PR 수(docs/api/profile.md "GitHub 기여 수", #84).
    // 저장하지 않는 조회지만 저장소 이름을 주소에 싣지 않으려고 POST다. 서버는 돌려준 숫자를 기록해 두고 프로젝트를 저장할 때 붙인다.
    // 숫자를 얻지 못한 칸은 null이고 전체는 200이다
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/github/contributions")
    fun countGitHubContributions(@Valid @RequestBody request: GitHubContributionsRequest, user: User) =
        GitHubContributionsResponse(
            socialLinkService.countGitHubContributions(user.id, request.validFullNames())
                .map(GitHubContributionItem::from),
        )
}

// fullNames: 셀 저장소의 소유자/저장소. 프로젝트 하나에 넣을 수 있는 수(10개)까지이고 모양은 프로젝트 본문의 fullName과 같다
data class GitHubContributionsRequest(
    @field:Size(min = 1, max = Project.MAX_GITHUB_REPOSITORY_COUNT) val fullNames: List<String>,
) {
    // 모양이 틀린 이름이 있으면 400(칸 이름만 알린다)
    fun validFullNames(): List<String> = fullNames.onEachIndexed { index, fullName ->
        if (!FULL_NAME.matches(fullName)) throw InvalidInputException("요청 값이 올바르지 않습니다: fullNames[$index]")
    }

    private companion object {
        val FULL_NAME = Regex(GitHubRepository.FULL_NAME_PATTERN)
    }
}

data class GitHubContributionsResponse(val items: List<GitHubContributionItem>)

// fullName은 보낸 그대로다. commitCount·issueCount·pullRequestCount는 얻지 못하면 null이다.
// importRequired가 true면 공개로 보이지 않는 저장소라 가져오기(POST /github/repositories)를 다시 한 뒤 세어야 한다
data class GitHubContributionItem(
    val fullName: String,
    val commitCount: Int?,
    val issueCount: Int?,
    val pullRequestCount: Int?,
    val importRequired: Boolean,
) {
    companion object {
        fun from(gitHubContribution: GitHubContribution) = GitHubContributionItem(
            gitHubContribution.fullName,
            gitHubContribution.commitCount,
            gitHubContribution.issueCount,
            gitHubContribution.pullRequestCount,
            gitHubContribution.importRequired,
        )
    }
}

// nextPage: 공개 목록(GET)의 다음 쪽 번호(마지막 쪽이면 null, 한 쪽은 100개까지). 가져오기(POST)는 한 번에 모두 주어 늘 null이다.
// truncated: 가져오기가 상한이나 기한에 걸려 일부만 읽었으면 true. 공개 목록은 늘 false다
data class GitHubRepositoriesResponse(
    val items: List<GitHubRepositoryItem>,
    val nextPage: Int?,
    val truncated: Boolean,
) {
    companion object {
        fun from(gitHubRepositoryPage: GitHubRepositoryPage) = GitHubRepositoriesResponse(
            gitHubRepositoryPage.items.map(GitHubRepositoryItem::from),
            gitHubRepositoryPage.nextPage,
            truncated = false,
        )

        fun from(gitHubRepositoryImport: GitHubRepositoryImport) = GitHubRepositoriesResponse(
            gitHubRepositoryImport.items.map(GitHubRepositoryItem::from),
            nextPage = null,
            truncated = gitHubRepositoryImport.truncated,
        )
    }
}

// fullName은 프로젝트 본문 gitHubRepositories[].fullName에 그대로 넣는다. owned는 저장소의 소유 계정이 연결한 계정인지다
// (역할은 프로젝트를 저장할 때 서버가 정한다).
// createdAt(포크는 포크한 시각)·pushedAt(빈 저장소는 null)은 폼이 작업 기간을 제안할 때의 근거다
data class GitHubRepositoryItem(
    val fullName: String,
    val private: Boolean,
    val owned: Boolean,
    val fork: Boolean,
    val createdAt: OffsetDateTime?,
    val pushedAt: OffsetDateTime?,
) {
    companion object {
        fun from(gitHubRepositorySummary: GitHubRepositorySummary) = GitHubRepositoryItem(
            gitHubRepositorySummary.fullName,
            gitHubRepositorySummary.private,
            gitHubRepositorySummary.owned,
            gitHubRepositorySummary.fork,
            gitHubRepositorySummary.createdAt,
            gitHubRepositorySummary.pushedAt,
        )
    }
}

// GitHub 인가로 받은 값. 핸들러는 @Valid로 형식만 본다. codeVerifier는 RFC 7636 형식(영문·숫자와 - . _ ~ 로 된 43~128자),
// redirectUri는 인가 요청에 쓴 주소 그대로(연결은 GITHUB_REDIRECT_URIS,
// 저장소 가져오기는 GITHUB_APP_REDIRECT_URIS 중 하나)
data class GitHubConnectRequest(
    @field:NotBlank @field:Size(max = 512) val code: String,
    @field:Pattern(regexp = "^[A-Za-z0-9._~-]{43,128}$") val codeVerifier: String,
    @field:NotBlank val redirectUri: String,
) {
    fun toAuthorization() = GitHubAuthorization(code, codeVerifier, redirectUri)
}

// 저장소 가져오기 본문. GitHub 연결과 같은 모양이지만 codeVerifier가 선택 칸이다: GitHub App 설치 화면에서 돌아온 code는
// 우리가 연 인가 요청이 아니라 PKCE 없이 온다(docs/api/profile.md "설치 화면에서 돌아온 code"). 값이 있을 때만 형식을 본다
data class GitHubImportRequest(
    @field:NotBlank @field:Size(max = 512) val code: String,
    @field:Pattern(regexp = "^[A-Za-z0-9._~-]{43,128}$") val codeVerifier: String? = null,
    @field:NotBlank val redirectUri: String,
) {
    fun toAuthorization() = GitHubAuthorization(code, codeVerifier, redirectUri)
}

// 연결 종류의 소셜 링크 고치기 본문: 공개 여부만 바꾼다(빠지면 400)
data class SocialLinkPatchRequest(val public: Boolean)
