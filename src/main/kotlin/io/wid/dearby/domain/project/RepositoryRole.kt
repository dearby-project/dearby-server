package io.wid.dearby.domain.project

// GitHub 저장소에서 내 역할. 사용자가 고르지 않고 서버가 GitHub에서 받은 기록으로 정한다(GitHubRepository.decidedBy, #84).
// 2026-11-10 전에는 사용자가 고른 값이었고, 그때 저장한 프로젝트에는 그 값이 남아 있다
enum class RepositoryRole {
    OWNER, // 저장소의 소유 계정이 연결한 GitHub 계정이다(조직 저장소는 조직이 소유자라 아니다)
    CONTRIBUTOR, // 소유자가 아니고 커밋이나 PR이 하나라도 있다
}
