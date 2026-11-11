package io.wid.dearby.domain.activity

// 참여 방식(#117, 2026-11-11 도메인 결정: 활동은 하나이고 참여 방식은 그 속성이다)
enum class JoinMode {
    EXTERNAL, // 바깥 신청 링크(applyUrl)로 지원한다. 수집한 활동은 모두 이것이다
    INSTANT, // 앱에서 바로 참여한다
    APPROVAL, // 앱에서 신청하고 개설자가 승인한다
}

// 활동의 참여 설정: 방식과 정원 · 최소 인원(앱 참여에만, 없으면 제한 없음). 최소 인원은 정원 이하다.
// 미달 처리 흐름은 fixabley/dearby-server#144가 정한다
data class Joining(val mode: JoinMode, val capacity: Int?, val minParticipants: Int?) {
    init {
        requireValid(mode != JoinMode.EXTERNAL || (capacity == null && minParticipants == null), "joinMode")
        requireValid(capacity == null || capacity in 1..MAX_CAPACITY, "capacity")
        requireValid(
            minParticipants == null || (minParticipants >= 1 && (capacity == null || minParticipants <= capacity)),
            "minParticipants",
        )
    }

    companion object {
        const val MAX_CAPACITY = 10_000
        val EXTERNAL = Joining(JoinMode.EXTERNAL, null, null)
    }
}
