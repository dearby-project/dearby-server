package io.wid.dearby.domain.project

// 프로젝트의 GitHub 저장소: 소유자/저장소와 사용자가 고른 내 역할. 확인 표시(GitHub 연결)는 2단계다
data class GitHubRepository(val fullName: String, val repositoryRole: RepositoryRole) {
    companion object {
        // 소유자는 영문·숫자로 시작하고 영문·숫자·_·- 39자까지, 저장소는 영문·숫자·.·_·- 100자까지(. 과 .. 은 안 된다).
        // 같은 저장소인지는 대소문자를 무시하고 본다(GitHub 이름이 그렇다)
        const val FULL_NAME_PATTERN = "^[A-Za-z0-9][A-Za-z0-9_-]{0,38}/(?!\\.{1,2}$)[A-Za-z0-9._-]{1,100}$"
    }
}
