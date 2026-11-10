package io.wid.dearby.application.profile.required

import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId

// GitHub 저장소에서 연결한 계정이 한 기여 수(docs/api/profile.md "GitHub 기여 수", #84). 구현은 adaptor/sociallink/github
interface GitHubContributionCounter {

    /**
     * 저장소마다 그 GitHub 계정의 커밋 수(기본 브랜치의 기여자 목록)·작성한 이슈 수·작성한 PR 수를 GitHub에서 받는다(넘긴 순서대로).
     * 그 사용자가 가져오기에서 쥐여 둔 GitHub App 사용자 토큰이 있으면 그 토큰으로 먼저 세고, 그 토큰으로 얻을 수 없는 저장소와
     * 쥔 토큰이 없을 때는 OAuth 앱 자격으로 센다(공개 저장소만 보인다).
     * 쥔 토큰은 쓰고도 폐기하지 않는다(쥐는 시간 동안 여러 번 쓴다). 숫자를 얻지 못한 칸(권한 없음·없는 저장소·한도·실패)은 null이고 전체를 실패시키지 않는다.
     * 실패로 돌리는 것은 세기 전에 계정의 지금 이름을 찾지 못했을 때뿐이다. 꺼져 있으면 GitHub를 부르기 전에 끝낸다.
     * @throws ServiceUnavailableException GitHub 연결 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws NotFoundException 그 GitHub 계정이 없을 때(GITHUB_ACCOUNT_NOT_FOUND)
     * @throws TooManyRequestsException 계정 이름을 찾다가 GitHub의 호출 한도에 걸렸을 때(GITHUB_RATE_LIMITED)
     * @throws UpstreamFailedException 계정 이름을 찾는데 GitHub가 응답하지 않거나 예상하지 못한 오류를 냈을 때
     */
    @Throws(
        ServiceUnavailableException::class,
        NotFoundException::class,
        TooManyRequestsException::class,
        UpstreamFailedException::class,
    )
    fun count(userId: UserId, gitHubAccountId: String, fullNames: List<String>): List<GitHubContribution>
}

// 저장소 하나에서 센 기여 수. 얻지 못한 칸은 null이다.
// owned: 저장소가 보였고 소유자가 연결한 GitHub 계정이다(fullName의 소유자 부분이 그 계정의 지금 이름). 조직 저장소·남의 저장소는 false.
// importRequired: 쥔 토큰으로도(없으면 건너뛴다) 앱 자격으로도 보이지 않았다(가져오기를 다시 하면 셀 수 있다. 없는 저장소와
// 넘겼거나 이름을 바꾼 저장소의 옛 이름도 이렇게 온다). 숫자 셋은 null이다. 다만 쥔 토큰이 한도나 403으로 막혀 앱 자격으로 넘어간
// 저장소는 앱 자격에 보이지 않아도 false다: 커밋 수는 null이고 이슈·PR 수는 쥔 토큰의 검색으로 올 수 있다
data class GitHubContribution(
    val fullName: String,
    val commitCount: Int?,
    val issueCount: Int?,
    val pullRequestCount: Int?,
    val owned: Boolean,
    val importRequired: Boolean,
)
