package io.wid.dearby.domain.authority

import java.util.UUID

// 권한의 범위가 되는 층. 위에서 아래로 조직 › 프로그램 › 활동이고 조직은 상위 조직 사슬을 가진다
enum class ScopeLevel {
    ORGANIZATION,
    PROGRAM,
    ACTIVITY,
    ;

    // 이 층에 정의한 역할에 넣을 수 있는 권한인지(권한이 뜻을 가지는 층이 이 층이거나 그 아래)
    fun accepts(permission: Permission) = permission.level >= this
}

// 범위 하나: 조직 · 프로그램 · 활동 가운데 하나의 id
data class Scope(val level: ScopeLevel, val id: UUID) {
    companion object {
        fun organization(id: UUID) = Scope(ScopeLevel.ORGANIZATION, id)
        fun program(id: UUID) = Scope(ScopeLevel.PROGRAM, id)
        fun activity(id: UUID) = Scope(ScopeLevel.ACTIVITY, id)
    }
}

// 판정할 범위와 그 위쪽 사슬. path는 target부터 위로(활동 → 프로그램 → 조직 → 상위 조직 …) 늘어놓은 것이고 첫 항목이 target이다.
// collected는 운영자가 관리하는 범위인지다(수집한 프로그램과 그 활동, 조직): 거기서는 운영자만 역할을 만들고 부여한다(#136 정할 것 2)
data class ScopeChain(val path: List<Scope>, val collected: Boolean) {
    init {
        require(path.isNotEmpty()) { "범위 사슬이 비었습니다" }
    }

    val target: Scope get() = path.first()

    operator fun contains(scope: Scope) = scope in path
}
