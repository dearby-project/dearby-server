package io.wid.dearby.domain.project

// GitHub 저장소에서 내 역할. 사용자가 고른 값이다. 저장소 목록의 owned와 어긋나는 소유자는 확인으로 치지 않는다(GitHubRepository.verifiedBy)
enum class RepositoryRole {
    OWNER,
    CONTRIBUTOR,
}
