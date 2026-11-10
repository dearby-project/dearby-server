package io.wid.dearby.application.profile.required

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId

// 사용자가 GitHub App에 내어 준 저장소 목록(비공개·조직 저장소 포함, docs/api/profile.md "GitHub 저장소 목록·가져오기", #77).
// 구현은 adaptor/sociallink/github
interface GitHubRepositoryImporter {

    /**
     * 클라이언트가 GitHub App 인가(PKCE)로 받은 code를 사용자 토큰으로 바꾸고, 그 토큰의 계정이 연결한 GitHub 계정인지 확인한 뒤
     * 사용자가 앱을 설치하며 고른 저장소 가운데 그 사용자가 접근할 수 있는 것을 모두 읽는다. 앱에 Contents 권한이 없어
     * 코드는 읽지 못한다. 꺼져 있으면 GitHub를 부르기 전에 끝낸다.
     * 목록을 읽은 토큰은 그 사용자의 기여 수 세기(GitHubContributionCounter, #84)에 쓰도록 서버 메모리에만 최대 10분 쥐었다가 폐기한다
     * (DB·로그에 넣지 않는다). 목록을 읽지 못했으면 바로 폐기한다.
     * 설치 수·저장소 수·기한의 상한에 걸리면 그때까지 읽은 것을 주고 truncated로 알린다. 정지되거나 지워진 설치는 건너뛴다.
     * @throws ServiceUnavailableException 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws InvalidInputException 허용하지 않은 redirectUri일 때, code가 틀렸거나 만료됐을 때(GITHUB_CODE_INVALID)
     * @throws ConflictException 인가한 GitHub 계정이 연결한 계정과 다를 때(GITHUB_ACCOUNT_MISMATCH)
     * @throws TooManyRequestsException GitHub의 호출 한도에 걸렸을 때(GITHUB_RATE_LIMITED)
     * @throws UpstreamFailedException GitHub가 응답하지 않거나 예상하지 못한 오류를 냈을 때
     */
    @Throws(
        ServiceUnavailableException::class,
        InvalidInputException::class,
        ConflictException::class,
        TooManyRequestsException::class,
        UpstreamFailedException::class,
    )
    fun list(userId: UserId, gitHubAccountId: String, gitHubAuthorization: GitHubAuthorization): GitHubRepositoryImport

    // 그 사용자의 쥔 토큰이 있으면 폐기한다(GitHub 연결을 끊을 때). 폐기가 실패해도 예외를 내지 않는다
    fun revokeHeldToken(userId: UserId)

    companion object {
        // GitHub의 호출 한도에 걸렸을 때의 code(공개 목록과 가져오기가 함께 쓴다)
        const val RATE_LIMITED = "GITHUB_RATE_LIMITED"
    }
}

// 가져온 저장소와, 상한이나 기한에 걸려 일부만 읽었는지
data class GitHubRepositoryImport(val items: List<GitHubRepositorySummary>, val truncated: Boolean)
