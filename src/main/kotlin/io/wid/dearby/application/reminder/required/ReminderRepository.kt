package io.wid.dearby.application.reminder.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.notification.NotificationType
import java.time.LocalDate
import java.time.OffsetDateTime

// 모집 마감 · 시작 알림의 저장소. 활동과 참가 기록은 읽기만 하고 보낸 기록(activity_reminders)만 쓴다. 구현은 adaptor/persistence
interface ReminderRepository {

    // 닫히지 않았고 모집 마감 날짜가 그 사이인 활동
    fun findClosingBetween(from: LocalDate, to: LocalDate): List<ActivityId>

    // 활동 기간(또는 구분 항목이 덮어쓴 기간)의 시작 날짜가 그 사이인 활동
    fun findStartingBetween(from: LocalDate, to: LocalDate): List<ActivityId>

    // 그 활동을 그 담은 방식으로 담은 사람(탈퇴한 사람은 빼고)
    fun findSavers(activityId: ActivityId, saveType: String): List<UserId>

    // 보낸 것으로 남긴다. 이미 남았으면 false(한 번만 보낸다)
    fun claim(userId: UserId, activityId: ActivityId, kind: NotificationType, key: String, at: OffsetDateTime): Boolean
}
