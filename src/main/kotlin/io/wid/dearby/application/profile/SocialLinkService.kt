package io.wid.dearby.application.profile

import io.wid.dearby.application.profile.required.GitHubAccountVerifier
import io.wid.dearby.application.profile.required.GitHubAuthorization
import io.wid.dearby.application.profile.required.GitHubContribution
import io.wid.dearby.application.profile.required.GitHubContributionCounter
import io.wid.dearby.application.profile.required.GitHubRepositoryImport
import io.wid.dearby.application.profile.required.GitHubRepositoryImporter
import io.wid.dearby.application.profile.required.GitHubRepositoryLister
import io.wid.dearby.application.profile.required.GitHubRepositoryPage
import io.wid.dearby.application.profile.required.GitHubRepositorySummary
import io.wid.dearby.application.verification.VerifiedItemService
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.profile.ProfileErrors
import io.wid.dearby.domain.profile.SocialLink
import io.wid.dearby.domain.profile.SocialLinkType
import io.wid.dearby.domain.verification.VerifiedItem
import io.wid.dearby.domain.verification.VerifiedSource
import org.springframework.stereotype.Service
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

// GitHub 연결(docs/api/profile.md "GitHub 연결")의 순서만 잡는다: GitHub 계정 확인(네트워크)을 트랜잭션 밖에서 끝내고
// ProfileService.connectSocialLink(프로필 행을 잠근 트랜잭션)로 넣는다. 여기에는 @Transactional을 붙이지 않는다:
// 네트워크 호출 동안 프로필 행을 잠그지 않으려는 것이고, 같은 빈 안에서 부르면 트랜잭션 프록시를 거치지 않아 빈을 나눴다
// (AuthService와 UserService도 같다). 공개 여부는 네트워크가 없어 ProfileService를 바로 부른다.
// 끊기는 ProfileService로 끊은 뒤 가져오기에서 쥔 GitHub 토큰을 폐기한다(#84).
// 저장소 목록·가져오기는 돌려주는 저장소를 확인 기록으로 남긴다(VerifiedItemService, #82): 프로젝트를 저장할 때 그 목록에 있던 저장소인지 본다.
// 기여 수 세기(#84)도 GitHub에서 받은 숫자를 같은 방식으로 남기고, 프로젝트를 저장할 때 그 숫자가 저장소에 붙는다
@Service
class SocialLinkService(
    private val gitHubAccountVerifier: GitHubAccountVerifier,
    private val gitHubRepositoryLister: GitHubRepositoryLister,
    private val gitHubRepositoryImporter: GitHubRepositoryImporter,
    private val gitHubContributionCounter: GitHubContributionCounter,
    private val profileService: ProfileService,
    private val verifiedItemService: VerifiedItemService,
) {

    private val imports =
        RequestLimit(IMPORT_LIMIT, REPOSITORIES_RATE_LIMITED, "GitHub 저장소를 너무 자주 불러왔습니다. $RETRY_LATER")
    private val counts = RequestLimit(COUNT_LIMIT, CONTRIBUTIONS_RATE_LIMITED, "GitHub 기여 수를 너무 자주 세었습니다. $RETRY_LATER")

    /**
     * GitHub 계정을 연결한다: 인가 code를 GitHub 계정으로 바꾸고 사용자 이름(login)과 GitHub 사용자 id를 프로필에 넣는다(Profile.connect).
     * 새로 연결한 항목은 비공개로 시작하고(#33), 같은 GitHub 계정을 다시 연결하면 사용자 이름만 새로 받는다
     * (GitHub에서 이름을 바꿨을 때 다시 연결한다).
     * @throws ConflictException 다른 GitHub 계정이 이미 연결돼 있을 때(SOCIAL_LINK_ALREADY_CONNECTED)
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND)
     * @throws ServiceUnavailableException GitHub 연결 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws InvalidInputException 허용하지 않은 redirectUri일 때, GitHub 기본 이메일이 인증되지 않았을 때
     * @throws AuthenticationFailedException 인가 code가 틀렸거나 만료됐을 때, codeVerifier·redirectUri가 인가 요청과 다를 때
     * @throws UpstreamFailedException GitHub가 응답하지 않거나 예상하지 못한 오류를 냈을 때
     */
    @Throws(
        ConflictException::class,
        NotFoundException::class,
        ServiceUnavailableException::class,
        InvalidInputException::class,
        AuthenticationFailedException::class,
        UpstreamFailedException::class,
    )
    fun connectGitHub(userId: UserId, gitHubAuthorization: GitHubAuthorization): SocialLink {
        val gitHubAccount = gitHubAccountVerifier.verify(gitHubAuthorization)
        return profileService.connectSocialLink(userId, SocialLinkType.GITHUB, gitHubAccount.login, gitHubAccount.id)
    }

    /**
     * GitHub 연결을 끊고, 가져오기에서 쥔 그 사용자의 GitHub 토큰이 있으면 바로 폐기하고,
     * 그 계정으로 받은 저장소 목록과 기여 수의 기록을 지운다(#84). 다른 계정으로 다시 연결한 뒤 프로젝트를 저장할 때
     * 옛 계정의 숫자와 소유 여부가 섞이지 않게 하려는 것이다. 프로젝트에 이미 저장된 값은 그대로다.
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), GitHub가 연결돼 있지 않을 때(SOCIAL_LINK_NOT_CONNECTED)
     */
    @Throws(NotFoundException::class)
    fun disconnectGitHub(userId: UserId) {
        profileService.disconnectSocialLink(userId, SocialLinkType.GITHUB)
        gitHubRepositoryImporter.revokeHeldToken(userId)
        verifiedItemService.forget(userId, VerifiedSource.GITHUB, VerifiedSource.GITHUB_CONTRIBUTION)
    }

    // 가져오기에서 쥔 그 사용자의 GitHub 토큰이 있으면 폐기한다(탈퇴할 때 컨트롤러가 부른다. 없으면 아무 일도 없다)
    fun revokeHeldGitHubToken(userId: UserId) = gitHubRepositoryImporter.revokeHeldToken(userId)

    /**
     * 연결한 GitHub 계정의 공개 저장소 한 쪽(#77). 프로젝트 폼이 골라 넣는다. 프로필을 읽고(트랜잭션은 그 안에서 끝난다) GitHub를 부른다.
     * 돌려주는 저장소는 확인 기록으로 남긴다(#82).
     * @throws InvalidInputException 쪽 번호가 1보다 작을 때
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), GitHub가 연결돼 있지 않을 때(SOCIAL_LINK_NOT_CONNECTED),
     * 연결한 GitHub 계정이 없어졌을 때(GITHUB_ACCOUNT_NOT_FOUND)
     * @throws ServiceUnavailableException GitHub 연결 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws TooManyRequestsException 한 사용자가 너무 자주 불렀을 때(GITHUB_REPOSITORIES_RATE_LIMITED),
     * GitHub의 호출 한도에 걸렸을 때(GITHUB_RATE_LIMITED)
     * @throws UpstreamFailedException GitHub가 응답하지 않거나 예상하지 못한 오류를 냈을 때
     */
    @Throws(
        InvalidInputException::class,
        NotFoundException::class,
        ServiceUnavailableException::class,
        TooManyRequestsException::class,
        UpstreamFailedException::class,
    )
    fun listGitHubRepositories(userId: UserId, page: Int): GitHubRepositoryPage {
        if (page < 1) throw InvalidInputException("쪽 번호는 1부터입니다")
        val gitHubAccountId = connectedGitHubAccountId(userId)
        countRequest(imports, userId)
        return gitHubRepositoryLister.list(gitHubAccountId, page).also { record(userId, it.items) }
    }

    /**
     * 사용자가 GitHub App에 내어 준 저장소(비공개·조직 저장소 포함)를 인가 code로 한 번에 읽는다(#77). 프로젝트 폼이 골라 넣는다.
     * 서버는 돌려주는 저장소의 이름과 owned만 확인 기록으로 남긴다(#82). 인가한 GitHub 계정은 연결한 계정이어야 한다.
     * 목록을 읽은 GitHub 토큰은 기여 수 세기(countGitHubContributions)에 쓰도록 서버 메모리에 최대 10분 쥔다(#84).
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), GitHub가 연결돼 있지 않을 때(SOCIAL_LINK_NOT_CONNECTED)
     * @throws TooManyRequestsException 한 사용자가 너무 자주 불렀을 때(GITHUB_REPOSITORIES_RATE_LIMITED),
     * GitHub의 호출 한도에 걸렸을 때(GITHUB_RATE_LIMITED)
     * @throws ServiceUnavailableException 가져오기 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws InvalidInputException 허용하지 않은 redirectUri일 때, code가 틀렸거나 만료됐을 때(GITHUB_CODE_INVALID)
     * @throws ConflictException 인가한 GitHub 계정이 연결한 계정과 다를 때(GITHUB_ACCOUNT_MISMATCH)
     * @throws UpstreamFailedException GitHub가 응답하지 않거나 예상하지 못한 오류를 냈을 때
     */
    @Throws(
        NotFoundException::class,
        TooManyRequestsException::class,
        ServiceUnavailableException::class,
        InvalidInputException::class,
        ConflictException::class,
        UpstreamFailedException::class,
    )
    fun importGitHubRepositories(userId: UserId, gitHubAuthorization: GitHubAuthorization): GitHubRepositoryImport {
        val gitHubAccountId = connectedGitHubAccountId(userId)
        countRequest(imports, userId)
        val gitHubRepositoryImport = gitHubRepositoryImporter.list(userId, gitHubAccountId, gitHubAuthorization)
        // 목록을 읽는 사이 연결을 끊었거나 다른 계정으로 바꿨으면 방금 쥔 토큰을 폐기하고 연결돼 있지 않은 것으로 돌린다.
        // 쥔 뒤에 확인한다: 끊기는 끊은 뒤 쥔 토큰을 폐기하므로, 어느 쪽이 먼저 끝나도 끊은 뒤에 토큰이 남지 않는다
        val connected = runCatching { connectedGitHubAccountId(userId) }
        if (connected.getOrNull() != gitHubAccountId) {
            gitHubRepositoryImporter.revokeHeldToken(userId)
            throw connected.exceptionOrNull() ?: ProfileErrors.socialLinkNotConnected(SocialLinkType.GITHUB, userId)
        }
        record(userId, gitHubRepositoryImport.items)
        return gitHubRepositoryImport
    }

    /**
     * 고른 저장소마다 연결한 GitHub 계정이 한 커밋 수·이슈 수·PR 수를 GitHub에서 받아 돌려주고 기록한다(#84).
     * 같은 저장소를 두 번 보내면(대소문자 무시) 한 번만 센다. 숫자를 얻지 못한 칸은 null이고 전체를 실패시키지 않는다.
     * 숫자를 하나라도 얻은 저장소는 확인 기록과 같은 방식으로 남기고(출처 GITHUB_CONTRIBUTION, 연결한 계정의 저장소인지도 함께),
     * 프로젝트를 저장할 때 그 숫자가 붙고 역할이 정해진다.
     * 다시 센 결과에서 얻지 못한 칸은 앞서 기록한 숫자를 덮지 않는다.
     * 형식(개수·이름 모양)은 요청 DTO가 먼저 확인한다.
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), GitHub가 연결돼 있지 않을 때(SOCIAL_LINK_NOT_CONNECTED),
     * 연결한 GitHub 계정이 없어졌을 때(GITHUB_ACCOUNT_NOT_FOUND)
     * @throws ServiceUnavailableException GitHub 연결 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws TooManyRequestsException 한 사용자가 너무 자주 세었을 때(GITHUB_CONTRIBUTIONS_RATE_LIMITED),
     * 계정 이름을 찾다가 GitHub의 호출 한도나 서버의 앱 자격 예산에 걸렸을 때(GITHUB_RATE_LIMITED)
     * @throws UpstreamFailedException 계정 이름을 찾는데 GitHub가 응답하지 않거나 예상하지 못한 오류를 냈을 때
     */
    @Throws(
        NotFoundException::class,
        ServiceUnavailableException::class,
        TooManyRequestsException::class,
        UpstreamFailedException::class,
    )
    fun countGitHubContributions(userId: UserId, fullNames: List<String>): List<GitHubContribution> {
        val gitHubAccountId = connectedGitHubAccountId(userId)
        countRequest(counts, userId)
        return gitHubContributionCounter.count(userId, gitHubAccountId, fullNames.distinctBy { it.lowercase() })
            .also { gitHubContributions ->
                verifiedItemService.record(
                    userId,
                    VerifiedSource.GITHUB_CONTRIBUTION,
                    gitHubContributions
                        .filter { it.commitCount != null || it.issueCount != null || it.pullRequestCount != null }
                        .map {
                            VerifiedItem(
                                itemKey = it.fullName,
                                owned = it.owned,
                                commitCount = it.commitCount,
                                issueCount = it.issueCount,
                                pullRequestCount = it.pullRequestCount,
                            )
                        },
                )
            }
    }

    // 사용자에게 돌려주는 저장소마다 (소유자/저장소, owned)를 남긴다. 클라이언트가 보낸 값이 아니라 GitHub가 준 목록이다
    private fun record(userId: UserId, gitHubRepositorySummaries: List<GitHubRepositorySummary>) =
        verifiedItemService.record(
            userId,
            VerifiedSource.GITHUB,
            gitHubRepositorySummaries.map { VerifiedItem(it.fullName, it.owned) },
        )

    private fun connectedGitHubAccountId(userId: UserId): String =
        profileService.myProfile(userId).profile.socialLink(SocialLinkType.GITHUB)?.externalId
            ?: throw ProfileErrors.socialLinkNotConnected(SocialLinkType.GITHUB, userId)

    // 저장소 목록·가져오기·기여 수 세기는 호출마다 우리 앱 자격으로 GitHub를 부르므로(공개 목록은 앱 전체가 시간당 5000번을 나눠 쓴다)
    // 한 사용자의 반복 호출이 한도를 태우지 않게 사용자마다 센다. 목록과 가져오기는 합쳐서(imports), 세기는 요청 하나가
    // GitHub를 훨씬 많이 불러(앱 자격으로 31번까지, 검색 20번까지) 따로 더 적게(counts) 센다.
    // 메모리에만 세어 서버를 다시 띄우면 비워지고 인스턴스가 여럿이면 인스턴스마다 따로 센다(지금은 하나다). 지난 창은 맵이 커졌을 때만 치운다
    private fun countRequest(requestLimit: RequestLimit, userId: UserId) {
        val windows = requestLimit.windows
        val now = Instant.now()
        if (windows.size > IMPORT_WINDOWS_TO_KEEP) windows.values.removeIf { it.startedAt + IMPORT_WINDOW <= now }
        var count = 1
        windows.compute(userId) { _, current ->
            if (current == null || current.startedAt + IMPORT_WINDOW <= now) {
                ImportWindow(now, 1)
            } else {
                count = current.count + 1
                current.copy(count = count)
            }
        }
        if (count > requestLimit.limit) {
            throw TooManyRequestsException(requestLimit.detail, "${requestLimit.code}: $userId", requestLimit.code)
        }
    }

    // 한 사용자의 저장소 목록·가져오기(또는 기여 수 세기) 횟수 창: 시작 시각과 그 뒤 부른 횟수
    private data class ImportWindow(val startedAt: Instant, val count: Int)

    // 사용자마다의 횟수 제한 하나: 10분에 limit번까지, 넘으면 code와 detail로 429. 사용자마다의 창을 가진다
    private class RequestLimit(val limit: Int, val code: String, val detail: String) {
        val windows = ConcurrentHashMap<UserId, ImportWindow>()
    }

    private companion object {
        // 저장소 목록·가져오기: 한 사용자가 10분에 30번까지(목록 한 쪽이 GitHub 호출 두 번이다)
        val IMPORT_WINDOW: Duration = Duration.ofMinutes(10)
        const val IMPORT_LIMIT = 30
        const val REPOSITORIES_RATE_LIMITED = "GITHUB_REPOSITORIES_RATE_LIMITED"

        // 기여 수 세기: 한 사용자가 10분에 5번까지(목록·가져오기와 따로 센다)
        const val COUNT_LIMIT = 5
        const val CONTRIBUTIONS_RATE_LIMITED = "GITHUB_CONTRIBUTIONS_RATE_LIMITED"
        const val RETRY_LATER = "잠시 뒤 다시 시도해 주세요"
        const val IMPORT_WINDOWS_TO_KEEP = 10_000
    }
}
