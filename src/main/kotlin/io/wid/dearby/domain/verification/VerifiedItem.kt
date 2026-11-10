package io.wid.dearby.domain.verification

import java.time.OffsetDateTime

// 서버가 바깥에서 받은 목록에 있던 항목 하나(확인 기록, #82). 증명하는 것은 그 시점에 그 계정·키로 접근할 수 있었다는 것까지다.
// itemKey는 그 목록의 키(패키지 이름·앱 번호·소유자/저장소)이고 저장소에는 해시로만 간다(VerifiedItemService).
// owned는 저장소의 소유 계정이 연결한 GitHub 계정인지다: 저장소 목록 기록(GITHUB)은 목록의 owned,
// 기여 수 기록(GITHUB_CONTRIBUTION)은 세기에서 저장소가 보였고 소유자 이름이 그 계정의 이름이었는지. 앱은 null이다.
// 기여 수 셋은 GitHub 기여 수 기록(GITHUB_CONTRIBUTION, #84)에만 있고 얻지 못한 칸은 null이다.
// verifiedAt은 기록한 시각(기여 수는 센 시각)이고 찾은 기록에만 있다(남길 때는 서비스가 시각을 정한다)
data class VerifiedItem(
    val itemKey: String,
    val owned: Boolean? = null,
    val commitCount: Int? = null,
    val issueCount: Int? = null,
    val pullRequestCount: Int? = null,
    val verifiedAt: OffsetDateTime? = null,
)
