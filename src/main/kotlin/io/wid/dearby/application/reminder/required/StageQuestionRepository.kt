package io.wid.dearby.application.reminder.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.ScheduleId
import java.time.LocalDate
import java.time.OffsetDateTime

// 선발 결과 묻기 알림의 저장소. 활동 · 일정 · 참가 기록은 읽기만 하고 보낸 기록(stage_questions)만 쓴다. 구현은 adaptor/persistence
interface StageQuestionRepository {

    // 본인 기록(앱 참여 신청이 아닌 지원함)으로 담은 사람과 그 활동 가운데, 통과 선택지가 있는 선발 일정의 시작 날짜가 그 사이인 것
    // (탈퇴한 사람은 뺀다)
    fun findCandidates(from: LocalDate, to: LocalDate): List<Pair<UserId, ActivityId>>

    // 그 일정의 첫 묻기를 보낸 시각(보내지 않았으면 null)
    fun firstSentAt(userId: UserId, scheduleId: ScheduleId): OffsetDateTime?

    // 보낸 것으로 남긴다. 이미 남았으면 false(한 번만 보낸다)
    fun claim(userId: UserId, scheduleId: ScheduleId, round: Int, at: OffsetDateTime): Boolean
}
