package io.wid.dearby.domain.project

import io.wid.dearby.domain.verification.VerifiedItem
import java.time.OffsetDateTime

// 프로젝트의 GitHub 저장소: 소유자/저장소와 사용자가 고른 내 역할, 서버가 GitHub에서 받은 저장소 목록에 있던 저장소인지(verified, #82),
// 서버가 GitHub에서 센 그 사용자의 기여 수(커밋·이슈·PR)와 센 시각(#84).
// verified는 그 시점에 연결한 GitHub 계정으로 그 저장소에 접근할 수 있었다는 것까지이고 작성자 증명이 아니다.
// 기여 수는 verified와 따로다: 세지 않았거나 얻지 못한 칸은 null이고, 숫자가 있다고 verified가 되지 않는다
data class GitHubRepository(
    val fullName: String,
    val repositoryRole: RepositoryRole,
    val verified: Boolean = false,
    val commitCount: Int? = null,
    val issueCount: Int? = null,
    val pullRequestCount: Int? = null,
    val countedAt: OffsetDateTime? = null,
) {

    // 확인 기록(그 사용자가 받은 저장소 목록에 있던 항목, 없으면 null)으로 확인 여부를 정한다. 역할은 사용자가 고른 대로 둔다.
    // 소유자라고 골랐는데 목록에서는 소유자가 아니었으면(owned false) 확인으로 치지 않는다
    fun verifiedBy(verifiedItem: VerifiedItem?) = copy(
        verified = verifiedItem != null && (repositoryRole != RepositoryRole.OWNER || verifiedItem.owned == true),
    )

    // 기여 수를 정한다: 서버가 센 기록(counted, 없으면 null)이 있으면 그 숫자와 센 시각으로 통째로 바꾸고,
    // 없으면 이미 저장한 저장소(saved, 없으면 null)의 숫자를 그대로 둔다. 둘 다 없으면 숫자가 없다
    fun countedBy(counted: VerifiedItem?, saved: GitHubRepository?) = when {
        counted != null -> copy(
            commitCount = counted.commitCount,
            issueCount = counted.issueCount,
            pullRequestCount = counted.pullRequestCount,
            countedAt = counted.verifiedAt,
        )

        saved != null -> copy(
            commitCount = saved.commitCount,
            issueCount = saved.issueCount,
            pullRequestCount = saved.pullRequestCount,
            countedAt = saved.countedAt,
        )

        else -> this
    }

    companion object {
        // 소유자는 영문·숫자로 시작하고 영문·숫자·_·- 39자까지, 저장소는 영문·숫자·.·_·- 100자까지(. 과 .. 은 안 된다).
        // 같은 저장소인지는 대소문자를 무시하고 본다(GitHub 이름이 그렇다)
        const val FULL_NAME_PATTERN = "^[A-Za-z0-9][A-Za-z0-9_-]{0,38}/(?!\\.{1,2}$)[A-Za-z0-9._-]{1,100}$"
    }
}
