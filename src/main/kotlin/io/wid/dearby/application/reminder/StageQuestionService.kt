package io.wid.dearby.application.reminder

import io.wid.dearby.application.notification.NotificationDraft
import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.participation.ParticipationView
import io.wid.dearby.application.reminder.required.StageQuestionRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.StatusKind
import io.wid.dearby.domain.notification.NotificationType
import io.wid.dearby.domain.participation.ParticipationStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

// 선발 결과 묻기 알림(STAGE_QUESTION, docs/api/notification.md "선발 결과 묻기", #112). 바깥 신청 활동을 본인 기록(지원함)으로 담은 사람에게
// 지금 단계(ParticipationState.currentStageId)가 결과를 묻는 일정(통과 선택지가 있다)이고 아직 기록이 없을 때, 그 일정의 발표 시각
// (from, 시각이 없으면 그날 18:00)이 지나면 묻는다. 하루가 지나도 기록이 없으면 한 번 더 묻고 그 뒤로는 묻지 않는다.
// participation(내 구분으로 해석한 일정과 상태), notification(알림 남기기)을 한 방향으로 부른다. 보낸 기록을 먼저 남긴다(한 번만 보내기).
// 트랜잭션 밖에서 돈다(알림 남기기의 규칙). 알림 설정 stageQuestion을 끄면 푸시가 나가지 않는다(알림 목록에는 남는다, NotificationService)
@Service
class StageQuestionService(
    private val stageQuestionRepository: StageQuestionRepository,
    private val participationService: ParticipationService,
    private val notificationService: NotificationService,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    fun sendDue() {
        val now = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)
        val candidates = stageQuestionRepository.findCandidates(
            now.toLocalDate().minusDays(LOOKBACK_DAYS),
            now.toLocalDate(),
        )
        val sent = candidates.count { (userId, activityId) ->
            participationService.find(userId, activityId)?.let { ask(userId, it, now) } ?: false
        }
        if (sent > 0) log.info("Stage questions: sent {}", sent)
    }

    // 지금 단계를 물을 때면 묻는다. 보냈으면 true
    private fun ask(userId: UserId, view: ParticipationView, now: LocalDateTime): Boolean {
        val schedule = target(view) ?: return false
        val passed = schedule.statusOptions.first { it.kind == StatusKind.PASSED }
        val announcedAt = schedule.from!!.let { it.date.atTime(it.time ?: UNKNOWN_ANNOUNCEMENT) }
        val round = round(userId, schedule, announcedAt, now) ?: return false
        if (!stageQuestionRepository.claim(userId, schedule.id, round, OffsetDateTime.now(ZoneOffset.UTC))) return false
        notificationService.notify(userId, draft(view, schedule, passed.id, round))
        return true
    }

    // 물을 일정: 본인 기록이고 선발 중인 활동의 지금 단계가 결과를 묻는 일정(통과 선택지, 날짜가 있음)이고 아직 기록이 없을 때. 아니면 null
    private fun target(view: ParticipationView): Schedule? {
        val state = view.state
        if (view.participation.application != null || !view.activity.program.viewable) return null
        if (state.status != ParticipationStatus.SELECTING) return null
        val schedule = state.resolved.schedules.firstOrNull { it.id == state.currentStageId } ?: return null
        return schedule.takeIf {
            it.id !in state.records && it.from != null &&
                it.statusOptions.any { option -> option.kind == StatusKind.PASSED }
        }
    }

    // 몇 번째 묻기인지: 발표 시각부터 24시간 안의 첫 묻기(1), 첫 묻기 뒤 24~48시간 사이의 다시 묻기(2). 물을 때가 아니면 null
    private fun round(userId: UserId, schedule: Schedule, announcedAt: LocalDateTime, now: LocalDateTime): Int? {
        if (now < announcedAt) return null
        val firstSentAt = stageQuestionRepository.firstSentAt(userId, schedule.id)
            ?.atZoneSameInstant(SEOUL)?.toLocalDateTime()
        return when {
            firstSentAt == null -> FIRST_ROUND.takeIf { now < announcedAt.plusHours(WINDOW_HOURS) }
            now >= firstSentAt.plusHours(WINDOW_HOURS) && now < firstSentAt.plusHours(2 * WINDOW_HOURS) -> SECOND_ROUND
            else -> null
        }
    }

    // 글: 목록 "{활동} {단계} 결과가 나왔나요? 결과를 남겨 주세요", 시스템 알림 "{활동} · {단계} 결과가 나왔나요?" / "결과를 남겨 주세요".
    // 단계 이름은 선발 단계(따로 적었으면 그 이름, 아니면 첫 진행 일정이나 발표의 제목)다
    private fun draft(
        view: ParticipationView,
        schedule: Schedule,
        passedId: java.util.UUID,
        round: Int,
    ): NotificationDraft {
        val name = view.activity.activity.name
        val stage =
            view.state.resolved.stages.firstOrNull { stage -> stage.schedules.any { it.id == schedule.id } }?.name
                ?: schedule.title
        val failed = schedule.statusOptions.firstOrNull { it.kind == StatusKind.FAILED }
        return NotificationDraft(
            type = NotificationType.STAGE_QUESTION,
            subject = name,
            message = "$name $stage 결과가 나왔나요? $BODY",
            pushTitle = "$name · $stage 결과가 나왔나요?",
            pushBody = BODY,
            activityId = view.activity.activity.id,
            iconUrl = view.activity.program.host?.logoUrl,
            thumbnailUrl = view.activity.program.program.cover?.url,
            data = buildMap {
                put("scheduleId", schedule.id.toString())
                put("passedStatusOptionId", passedId.toString())
                failed?.let { put("failedStatusOptionId", it.id.toString()) }
                put("round", round.toString())
            },
        )
    }

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        val UNKNOWN_ANNOUNCEMENT: LocalTime = LocalTime.of(18, 0) // 시각이 없는 발표는 그날 18:00(시안 ㉖)
        const val WINDOW_HOURS = 24L
        const val LOOKBACK_DAYS = 3L // 두 번째 묻기는 발표 뒤 길어야 72시간 안이다
        const val FIRST_ROUND = 1
        const val SECOND_ROUND = 2
        const val BODY = "결과를 남겨 주세요"
    }
}
