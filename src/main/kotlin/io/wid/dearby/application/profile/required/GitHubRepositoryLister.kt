package io.wid.dearby.application.profile.required

import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UpstreamFailedException
import java.time.OffsetDateTime

// 연결한 GitHub 계정의 공개 저장소 목록(docs/api/profile.md "GitHub 저장소 목록·가져오기", #77). 구현은 adaptor/sociallink/github
interface GitHubRepositoryLister {

    /**
     * GitHub 사용자 id로 그 계정의 공개 저장소를 최근에 push한 순서로 한 쪽 읽는다(소유하지 않은 저장소가 어디까지 오는지는 확인하지 못했다).
     * 사용자의 GitHub 토큰 없이 OAuth 앱 자격으로 공개 정보만 읽는다. 꺼져 있으면 GitHub를 부르기 전에 끝낸다.
     * @throws ServiceUnavailableException 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws NotFoundException 그 GitHub 계정이 없을 때(GITHUB_ACCOUNT_NOT_FOUND)
     * @throws TooManyRequestsException GitHub의 호출 한도에 걸렸을 때(GITHUB_RATE_LIMITED)
     * @throws UpstreamFailedException GitHub가 응답하지 않거나 예상하지 못한 오류를 냈을 때
     */
    @Throws(
        ServiceUnavailableException::class,
        NotFoundException::class,
        TooManyRequestsException::class,
        UpstreamFailedException::class,
    )
    fun list(gitHubAccountId: String, page: Int): GitHubRepositoryPage
}

// 저장소 한 쪽. nextPage는 다음 쪽 번호이고 마지막 쪽이면 null이다
data class GitHubRepositoryPage(val items: List<GitHubRepositorySummary>, val nextPage: Int?)

// 저장소 하나에서 프로젝트 폼에 필요한 것만(#77 "민감정보 제외"): 소유자/저장소, 비공개인지, 연결한 계정이 소유자인지(조직 저장소·남의 저장소면 false),
// 포크인지, 만든 시각(포크는 포크한 시각), 마지막 push 시각(빈 저장소는 null). 설명·주제·언어·기본 브랜치·주소는 읽지 않는다
data class GitHubRepositorySummary(
    val fullName: String,
    val private: Boolean,
    val owned: Boolean,
    val fork: Boolean,
    val createdAt: OffsetDateTime?,
    val pushedAt: OffsetDateTime?,
)
