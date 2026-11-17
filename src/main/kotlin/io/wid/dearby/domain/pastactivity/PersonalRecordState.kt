package io.wid.dearby.domain.pastactivity

import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.participation.EndReason
import io.wid.dearby.domain.participation.NextEvent
import io.wid.dearby.domain.participation.NextEventType
import io.wid.dearby.domain.participation.ParticipationStatus
import java.time.LocalDate
import java.time.LocalDateTime

// 개인 기록(이어지지 않은 등록 요청)의 지금 상태. 내 활동의 상태(ParticipationState)와 같은 규칙을 기간만으로 정한다: 참가 확정이라
// 선발 단계가 없고, 기간이 끝났으면 끝남(PERIOD_OVER), 시작했으면 참여 중, 아니면 대기 중이다. 끝 달을 모르면 끝나지 않는다.
// date는 참여 이력의 날짜(시작한 기록은 시작일, 시작 전이면 시작일), next는 활동 시작 · 끝 가운데 지나지 않은 첫째다
data class PersonalRecordState(
    val period: MomentRange,
    val status: ParticipationStatus,
    val endReason: EndReason?,
    val next: NextEvent?,
    val date: LocalDate,
) {
    companion object {
        fun of(request: PastActivityRequest, now: LocalDateTime): PersonalRecordState {
            val period = request.period
            val from = checkNotNull(period.from)
            val start = from.date.atTime(RecruitmentStatus.UNKNOWN_START)
            val end = period.to?.date?.atTime(RecruitmentStatus.UNKNOWN_END)
            val status = when {
                end != null && now > end -> ParticipationStatus.ENDED
                now >= start -> ParticipationStatus.PARTICIPATING
                else -> ParticipationStatus.WAITING
            }
            val next = when {
                status == ParticipationStatus.ENDED -> null
                now < start -> NextEvent(NextEventType.PERIOD_START, null, from)
                else -> period.to?.let { NextEvent(NextEventType.PERIOD_END, null, it) }
            }
            return PersonalRecordState(
                period = period,
                status = status,
                endReason = EndReason.PERIOD_OVER.takeIf { status == ParticipationStatus.ENDED },
                next = next,
                date = from.date,
            )
        }
    }
}
