package io.wid.dearby.application.profile.required

import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException

// GitHub 계정 확인(소셜 링크의 GitHub 연결, docs/api/profile.md "GitHub 연결"). 구현은 adaptor/sociallink/github
interface GitHubAccountVerifier {

    /**
     * 클라이언트가 PKCE로 받은 OAuth 인가 code를 GitHub 계정으로 바꾼다. 네트워크 호출이라 트랜잭션 밖에서 부른다.
     * 받은 GitHub 토큰은 사용자 조회에만 쓰고 저장하지 않는다. 꺼져 있으면 GitHub를 부르기 전에 끝낸다.
     * @throws ServiceUnavailableException 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws InvalidInputException 허용하지 않은 redirectUri일 때
     * @throws AuthenticationFailedException code가 틀렸거나 만료됐을 때, codeVerifier·redirectUri가 인가 요청과 다를 때
     * @throws UpstreamFailedException GitHub가 응답하지 않거나 예상하지 못한 오류를 냈을 때
     */
    @Throws(
        ServiceUnavailableException::class,
        InvalidInputException::class,
        AuthenticationFailedException::class,
        UpstreamFailedException::class,
    )
    fun verify(gitHubAuthorization: GitHubAuthorization): GitHubAccount
}

// 클라이언트가 GitHub 인가로 받은 값: 인가 code, 인가 요청의 code_challenge(S256)를 만든 원래 값, 인가 요청에 쓴 redirect_uri 그대로.
// codeVerifier가 null인 것은 저장소 가져오기에서만이다: GitHub App 설치 화면이 시작한 인가는 우리가 연 인가 요청이 아니라
// code_challenge를 실을 수 없다. GitHub 연결은 늘 값이 있다(요청 DTO가 요구한다)
data class GitHubAuthorization(val code: String, val codeVerifier: String?, val redirectUri: String)

// GitHub 계정: 사용자 id(바뀌지 않는 숫자, 문자열로 둔다)와 사용자 이름(login, 사용자가 GitHub에서 바꿀 수 있다)
data class GitHubAccount(val id: String, val login: String)
