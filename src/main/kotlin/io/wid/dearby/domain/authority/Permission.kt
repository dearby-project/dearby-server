package io.wid.dearby.domain.authority

// 권한: 서버가 정한 고정 목록이다(#136, 사용자가 새로 만들 수 없다). key는 API와 DB(roles.permissions, V31 check)에 쓰는 이름이다.
// level은 뜻을 가지는 가장 높은 층이다: 그 층과 그 위에 정의한 역할에만 넣을 수 있다(활동에 정의한 역할에 program.create는 뜻이 없다).
// 역할 관리(role.manage · role.assign)는 어느 층에서나 뜻을 가진다
enum class Permission(val key: String, val level: ScopeLevel) {
    ORGANIZATION_EDIT("organization.edit", ScopeLevel.ORGANIZATION),
    PROGRAM_CREATE("program.create", ScopeLevel.ORGANIZATION),
    PROGRAM_EDIT("program.edit", ScopeLevel.PROGRAM),
    ACTIVITY_CREATE("activity.create", ScopeLevel.PROGRAM),
    ACTIVITY_EDIT("activity.edit", ScopeLevel.ACTIVITY),
    PARTICIPANT_VIEW("participant.view", ScopeLevel.ACTIVITY),
    PARTICIPANT_DECIDE("participant.decide", ScopeLevel.ACTIVITY),
    ROLE_MANAGE("role.manage", ScopeLevel.ACTIVITY),
    ROLE_ASSIGN("role.assign", ScopeLevel.ACTIVITY),
    NOTICE_WRITE("notice.write", ScopeLevel.ACTIVITY),
    ASSIGNMENT_MANAGE("assignment.manage", ScopeLevel.ACTIVITY),
    SUBMISSION_EVALUATE("submission.evaluate", ScopeLevel.ACTIVITY),
    ACTIVITY_SPACE_MANAGE("activitySpace.manage", ScopeLevel.ACTIVITY),
    ;

    companion object {
        private val BY_KEY = entries.associateBy { it.key }

        // 모르는 키면 null
        fun ofKey(key: String): Permission? = BY_KEY[key]
    }
}
