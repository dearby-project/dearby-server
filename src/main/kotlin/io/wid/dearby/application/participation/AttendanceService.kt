package io.wid.dearby.application.participation

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.notification.NotificationDraft
import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.application.participation.required.ParticipationRepository
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.notification.Notification
import io.wid.dearby.domain.notification.NotificationType
import io.wid.dearby.domain.participation.ApprovalStatus
import io.wid.dearby.domain.participation.Participation
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

// "참여했어요"와 참여 확인 요청의 알림(docs/api/participation.md "지난 활동 추가"의 "알림"). 쓰기는 ParticipationService가 자기 트랜잭션에서
// 하고, 이 클래스는 트랜잭션을 끝낸 뒤 알림을 남긴다(알림 남기기의 규칙: 트랜잭션 밖에서 부른다).
// 새 참여 확인 요청 → 그 활동의 호스트(participant.decide)에게 CONFIRMATION_REQUESTED, 확인 · 거절 → 요청한 회원에게 CONFIRMATION_RESULT
@Service
class AttendanceService(
    private val participationService: ParticipationService,
    private val participationRepository: ParticipationRepository,
    private val activityService: ActivityService,
    private val authorityService: AuthorityService,
    private val notificationService: NotificationService,
    private val uploadService: UploadService,
) {

    /**
     * "참여했어요"(ParticipationService.attend). 호스트가 연 활동에 참여 확인 요청을 새로 냈으면 호스트에게 알린다.
     * @throws NotFoundException 없는 활동
     * @throws ConflictException ParticipationService.attend와 같다
     * @throws InvalidInputException 그 활동의 항목이 아닌 trackIds
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    fun attend(
        user: User,
        activityId: ActivityId,
        trackIds: Collection<TrackId>?,
        completed: Boolean,
    ): ParticipationView {
        val attended = participationService.attend(user.id, activityId, trackIds, completed)
        if (attended.requested) notifyRequested(user.id, attended.view.activity)
        return attended.view
    }

    /**
     * 호스트가 참여 확인 요청을 확인 · 거절한다(ParticipationService.decideConfirmation). 상태가 바뀌었으면 요청한 회원에게 알린다.
     * @throws NotFoundException 없는 활동, 참여 확인 요청이 없을 때(CONFIRMATION_REQUEST_NOT_FOUND)
     * @throws ForbiddenException participant.decide가 없을 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    fun decideConfirmation(
        user: User,
        activityId: ActivityId,
        requesterId: UserId,
        status: ApprovalStatus,
        completed: Boolean?,
    ): ApplicantView {
        val decision = participationService.decideConfirmation(user, activityId, requesterId, status, completed)
        if (decision.changed) notifyDecided(decision.participation)
        return decision.applicant
    }

    // 새 참여 확인 요청을 그 활동의 호스트(그 범위와 위쪽에서 participant.decide가 든 역할을 받은 사람들, 운영자 계정은 빼고)에게 알린다.
    // 지난 활동 등록 요청을 호스트가 연 활동에 이을 때(PastActivityService)도 부른다. 트랜잭션 밖에서 부른다
    fun notifyRequested(requesterId: UserId, view: ActivityView) {
        val activity = view.activity
        val applicant = participationRepository.findApplicant(activity.id, requesterId) ?: return
        val name = applicant.name ?: applicant.handle ?: "회원"
        val requestedCompletion = applicant.application.requestedCompletion
        val draft = NotificationDraft(
            type = NotificationType.CONFIRMATION_REQUESTED,
            subject = name.take(Notification.MAX_SUBJECT_LENGTH),
            message = "${name}님이 ${activity.name}에 참여했다고 확인을 요청했어요".take(Notification.MAX_MESSAGE_LENGTH),
            pushTitle = activity.name,
            pushBody = if (requestedCompletion) "${name}님이 참여 · 수료 확인을 요청했어요" else "${name}님이 참여 확인을 요청했어요",
            activityId = activity.id,
            iconUrl = uploadService.publicUrl(applicant.imageKey),
            thumbnailUrl = view.program.program.cover?.url,
            data = mapOf(
                "requesterId" to requesterId.toString(),
                "requestedCompletion" to requestedCompletion.toString(),
            ),
        )
        authorityService.holders(Scope.activity(activity.id), Permission.PARTICIPANT_DECIDE)
            .filter { it != requesterId }
            .forEach { notificationService.notify(it, draft) }
    }

    // 확인 · 거절의 결과를 요청한 회원에게 알린다. 기존 승인 · 거절 주소(SelectionService.decide)로 결정했을 때도 부른다. 트랜잭션 밖에서 부른다
    fun notifyDecided(participation: Participation) {
        val application = participation.application ?: return
        val view =
            activityService.find(listOf(participation.activityId), seoulNow())[participation.activityId] ?: return
        val name = view.activity.name
        val approved = application.status == ApprovalStatus.APPROVED
        val completed = approved && participation.completion != null
        val (message, body) = when {
            completed -> "$name 참여와 수료가 확인됐어요" to "활동 기록에 확정으로 올라갔어요"
            approved -> "$name 참여가 확인됐어요" to "활동 기록에 확정으로 올라갔어요"
            else -> "$name 참여 확인 요청이 거절됐어요" to "내 활동에서 볼 수 있어요"
        }
        notificationService.notify(
            participation.userId,
            NotificationDraft(
                type = NotificationType.CONFIRMATION_RESULT,
                subject = name.take(Notification.MAX_SUBJECT_LENGTH),
                message = message.take(Notification.MAX_MESSAGE_LENGTH),
                pushTitle = name,
                pushBody = body,
                activityId = view.activity.id,
                iconUrl = view.program.host?.logoUrl,
                thumbnailUrl = view.program.program.cover?.url,
                data = mapOf("result" to application.status.name, "completed" to completed.toString()),
            ),
        )
    }

    private fun seoulNow() = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}
