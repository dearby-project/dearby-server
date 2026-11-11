package io.wid.dearby.domain.activity

import java.time.LocalDateTime
import java.time.LocalTime

// 모집 상태(docs/api/activity.md "모집 상태", #97). 저장하지 않고 모집 기간과 지금 시각으로 정한다.
// 모집 기간은 구분 항목이 덮어쓸 수 없어 상태는 항목과 관계없다. 활동 기간(period)은 보지 않는다.
// 목록의 거르기·정렬은 같은 규칙을 SQL로 한 벌 더 둔다(adaptor/persistence/RecruitmentConditions.kt). 바꿀 때는 둘을 함께 바꾼다
enum class RecruitmentStatus {
    OPEN, // 모집 중: 마감을 알고, 시작했고(시작을 모르면 이미 시작한 것), 마감 분이 지나지 않았다
    UPCOMING, // 모집 예정: 시작을 알고 아직 시작 전이다
    CLOSED, // 그 밖의 모든 것: 마감이 지났다, 모집 기간이 없다, 시작만 알고 이미 시작했다(마감을 몰라 지원할 수 있는지 정하지 않는다)
    ;

    companion object {
        val UNKNOWN_START: LocalTime = LocalTime.MIDNIGHT // 시각 없는 시작은 그날 00:00부터
        val UNKNOWN_END: LocalTime = LocalTime.of(23, 59) // 시각 없는 마감은 그날 23:59(그 분이 끝날 때까지)

        // now는 서울 벽시계 시각을 분까지 자른 것이다(application이 만든다). 시작 분부터 마감 분까지(둘 다 포함) 모집 중이다.
        // 개설자가 닫은 활동(closed, #117)은 모집 기간과 관계없이 CLOSED다
        fun of(recruitment: MomentRange, now: LocalDateTime, closed: Boolean = false): RecruitmentStatus {
            if (closed) return CLOSED
            val start = recruitment.from?.let { it.date.atTime(it.time ?: UNKNOWN_START) }
            val end = recruitment.to?.let { it.date.atTime(it.time ?: UNKNOWN_END) }
            return when {
                start != null && now < start -> UPCOMING
                end != null && now <= end -> OPEN
                else -> CLOSED
            }
        }
    }
}
