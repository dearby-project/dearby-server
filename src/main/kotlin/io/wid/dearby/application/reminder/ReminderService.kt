package io.wid.dearby.application.reminder

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.notification.NotificationDraft
import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.reminder.required.ReminderRepository
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.notification.NotificationType
import io.wid.dearby.domain.participation.ParticipationStatus
import io.wid.dearby.domain.participation.SaveType
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

// 모집 마감 임박(RECRUITMENT_DEADLINE)과 시작 하루 전(EVENT_REMINDER) 알림(docs/api/notification.md "모집 마감 · 시작 알림").
// activity(활동 읽기), participation(내 구분으로 해석한 기간과 상태), notification(알림 남기기)을 한 방향으로 부른다.
// 1분마다(adaptor/scheduling/ReminderScheduler) 24시간 안에 든 마감 · 시작을 찾아 사람마다 한 번 보낸다(보낸 기록을 먼저 남긴다).
// 트랜잭션 밖에서 돈다(알림 남기기의 규칙)
@Service
class ReminderService(
    private val reminderRepository: ReminderRepository,
    private val activityService: ActivityService,
    private val participationService: ParticipationService,
    private val notificationService: NotificationService,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    fun sendDue() {
        val now = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)
        val sent = deadlines(now) + starts(now)
        if (sent > 0) log.info("Activity reminders: sent {}", sent)
    }

    // 모집 마감 24시간 전: 모집 중인 활동을 찜하고 아직 지원하지 않은 사람에게(지원함 · 앱 참여 신청을 한 사람은 받지 않는다)
    private fun deadlines(now: LocalDateTime): Int {
        val ids = reminderRepository.findClosingBetween(now.toLocalDate(), now.toLocalDate().plusDays(1))
        if (ids.isEmpty()) return 0
        return activityService.find(ids, now).values.sumOf { view ->
            val end = view.activity.recruitment.to?.end() ?: return@sumOf 0
            if (view.recruitmentStatus != RecruitmentStatus.OPEN || !view.program.viewable || !within(end, now)) {
                return@sumOf 0
            }
            reminderRepository.findSavers(view.activity.id, SaveType.BOOKMARKED.name).count { userId ->
                send(userId, view, NotificationType.RECRUITMENT_DEADLINE, end, "모집 마감까지 하루 남았어요")
            }
        }
    }

    // 시작 24시간 전: 참가가 정해졌고 아직 시작하지 않은 사람(대기 중)에게. 시작은 그 사람의 구분으로 해석한 활동 기간의 시작이다
    private fun starts(now: LocalDateTime): Int {
        val ids = reminderRepository.findStartingBetween(now.toLocalDate(), now.toLocalDate().plusDays(1))
        if (ids.isEmpty()) return 0
        return activityService.find(ids, now).values.sumOf { view ->
            reminderRepository.findSavers(view.activity.id, SaveType.APPLIED.name).count { userId ->
                val state = participationService.find(userId, view.activity.id)?.state ?: return@count false
                val start = state.resolved.period.from?.start() ?: return@count false
                state.status == ParticipationStatus.WAITING && within(start, now) &&
                    send(userId, view, NotificationType.EVENT_REMINDER, start, "곧 시작해요")
            }
        }
    }

    // 보낸 기록을 먼저 남기고(이미 있으면 보내지 않는다) 알린다
    private fun send(
        userId: java.util.UUID,
        view: ActivityView,
        type: NotificationType,
        at: LocalDateTime,
        body: String,
    ): Boolean {
        if (!reminderRepository.claim(
                userId,
                view.activity.id,
                type,
                at.format(KEY),
                OffsetDateTime.now(ZoneOffset.UTC),
            )
        ) {
            return false
        }
        val name = view.activity.name
        notificationService.notify(
            userId,
            NotificationDraft(
                type = type,
                subject = name,
                message = "$name $body",
                pushTitle = name,
                pushBody = body,
                activityId = view.activity.id,
                iconUrl = view.program.host?.logoUrl,
                thumbnailUrl = view.program.program.cover?.url,
            ),
        )
        return true
    }

    // 지금부터 24시간 안(지금 이후)
    private fun within(at: LocalDateTime, now: LocalDateTime) = at > now && at <= now.plusHours(WINDOW_HOURS)

    private fun Moment.end(): LocalDateTime = date.atTime(time ?: RecruitmentStatus.UNKNOWN_END)

    private fun Moment.start(): LocalDateTime = date.atTime(time ?: RecruitmentStatus.UNKNOWN_START)

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        val KEY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmm")
        const val WINDOW_HOURS = 24L
    }
}
