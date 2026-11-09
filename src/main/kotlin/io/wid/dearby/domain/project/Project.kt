package io.wid.dearby.domain.project

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import java.time.YearMonth

// 프로젝트(2026-11-09 사용자 결정: user·profile과 별개 도메인이고 주인 사용자만 참조한다).
// 작업 기간은 연·월이고 끝(to)이 없으면 진행 중이다. 관련 앱·GitHub 저장소는 넣은 순서대로 두고 같은 것은 한 번만 넣는다
data class Project(
    val id: ProjectId,
    val userId: UserId,
    val name: String,
    val from: YearMonth,
    val to: YearMonth?,
    val relatedApps: List<RelatedApp>,
    val gitHubRepositories: List<GitHubRepository>,
) {
    init {
        if (to != null && to < from) throw InvalidInputException("작업 기간의 끝은 시작보다 앞일 수 없습니다")
        if (relatedApps.distinctBy { it.url }.size != relatedApps.size) {
            throw InvalidInputException("같은 앱이 두 번 들어 있습니다")
        }
        if (gitHubRepositories.distinctBy { it.fullName.lowercase() }.size != gitHubRepositories.size) {
            throw InvalidInputException("같은 GitHub 저장소가 두 번 들어 있습니다")
        }
    }

    companion object {
        const val MAX_NAME_LENGTH = 100 // projects.name
        const val MAX_RELATED_APP_COUNT = 10
        const val MAX_GITHUB_REPOSITORY_COUNT = 10

        // 사용자마다 지우지 않은 프로젝트 수의 상한(2026-11-10 사용자 결정, #27). 지운 프로젝트는 세지 않는다
        const val MAX_COUNT_PER_USER = 20
    }
}
