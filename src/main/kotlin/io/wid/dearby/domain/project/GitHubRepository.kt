package io.wid.dearby.domain.project

import io.wid.dearby.domain.verification.VerifiedItem
import java.time.OffsetDateTime

// 프로젝트의 GitHub 저장소: 소유자/저장소, 서버가 정한 내 역할(정하지 못하면 null), 서버가 역할을 확인했는지(verified),
// 서버가 GitHub에서 센 그 사용자의 기여 수(커밋·이슈·PR)와 센 시각(#84).
// 역할도 숫자도 사용자가 보낸 값이 아니라 서버가 GitHub에서 받은 기록으로만 정한다.
// verified는 "서버가 이 역할을 확인했다"이다. 2026-11-10 전에 사용자가 고른 역할로 저장한 저장소는 역할이 있어도 false다
// (V20이 그때의 verified를 모두 내렸다)
data class GitHubRepository(
    val fullName: String,
    val repositoryRole: RepositoryRole? = null,
    val verified: Boolean = false,
    val commitCount: Int? = null,
    val issueCount: Int? = null,
    val pullRequestCount: Int? = null,
    val countedAt: OffsetDateTime? = null,
) {

    // 역할과 확인 여부를 정한다. listed: 그 사용자가 받은 저장소 목록의 기록, counted: 그 저장소를 센 기록(둘 다 없으면 null),
    // saved: 이미 저장한 저장소(만들기와 새로 넣은 저장소는 null).
    // 소유자: 목록이나 세기 기록에서 저장소의 소유 계정이 연결한 GitHub 계정이었다(owned). 조직 저장소는 소유자가 되지 않는다.
    // 기여자: 소유자가 아니고 센 기록의 커밋 수나 PR 수가 1 이상이다.
    // 기여 없음: 센 기록의 커밋 수와 PR 수가 둘 다 숫자 0이다. 이때만 역할을 없앤다(확인도 false).
    // 그 밖은 모르는 것이다(센 기록이 없다, 커밋 수나 PR 수를 얻지 못했다): 저장한 역할과 확인 여부를 그대로 둔다.
    // 모름과 없음을 가른다: 숫자를 얻지 못한 세기가 확인된 역할을 내리지 않는다. 정해진 역할만 확인된 것이다
    fun decidedBy(listed: VerifiedItem?, counted: VerifiedItem?, saved: GitHubRepository?): GitHubRepository {
        val contributed = (counted?.commitCount ?: 0) > 0 || (counted?.pullRequestCount ?: 0) > 0
        val decided = when {
            listed?.owned == true || counted?.owned == true -> RepositoryRole.OWNER
            contributed -> RepositoryRole.CONTRIBUTOR
            else -> null
        }
        val noContribution = counted?.commitCount == 0 && counted.pullRequestCount == 0
        return if (decided != null || noContribution) {
            copy(repositoryRole = decided, verified = decided != null)
        } else {
            copy(repositoryRole = saved?.repositoryRole, verified = saved?.verified == true)
        }
    }

    // 기여 수를 정한다: 서버가 센 기록(counted, 없으면 null)의 숫자를 칸마다 쓰고, 기록에 없는 칸(null)은 이미 저장한 저장소
    // (saved, 없으면 null)의 숫자를 그대로 둔다. null은 저장한 숫자를 덮지 않는다. 센 시각은 기록이 있으면 그 시각
    // (기록은 숫자를 하나라도 얻었을 때만 남는다), 없으면 저장한 시각이다
    fun countedBy(counted: VerifiedItem?, saved: GitHubRepository?) = copy(
        commitCount = counted?.commitCount ?: saved?.commitCount,
        issueCount = counted?.issueCount ?: saved?.issueCount,
        pullRequestCount = counted?.pullRequestCount ?: saved?.pullRequestCount,
        countedAt = counted?.verifiedAt ?: saved?.countedAt,
    )

    companion object {
        // 소유자는 영문·숫자로 시작하고 영문·숫자·_·- 39자까지, 저장소는 영문·숫자·.·_·- 100자까지(. 과 .. 은 안 된다).
        // 같은 저장소인지는 대소문자를 무시하고 본다(GitHub 이름이 그렇다)
        const val FULL_NAME_PATTERN = "^[A-Za-z0-9][A-Za-z0-9_-]{0,38}/(?!\\.{1,2}$)[A-Za-z0-9._-]{1,100}$"
    }
}
