package io.wid.dearby.application.recruitmentalert

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.notification.NotificationDraft
import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.application.recruitmentalert.required.RecruitmentAlertRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.notification.NotificationType
import io.wid.dearby.domain.user.User
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

// 발견의 "열리면 알림"(docs/api/discover.md "열리면 알림", 계약 "발견"): 모집 예정인 활동에 걸어 두면 모집이 시작될 때 알림을 한 번 보낸다.
// activity(활동 읽기)와 notification(알림 남기기), authority(호스트의 개수 보기)를 한 방향으로 부르고 그쪽은 이 도메인을 모른다.
// 건 행에는 모집 시작 시각을 두지 않는다: 1분마다 도는 작업(adaptor/scheduling/RecruitmentAlertScheduler)이 활동의 지금 모집 상태를
// 보고 모집 예정이 아니게 된 행을 거둔다. 그래서 모집 시작일이 바뀌면 바뀐 날에 나가고, 닫거나 지운 활동의 행은 보내지 않고 없어진다
@Service
class RecruitmentAlertService(
    private val recruitmentAlertRepository: RecruitmentAlertRepository,
    private val activityService: ActivityService,
    private val notificationService: NotificationService,
    private val authorityService: AuthorityService,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 그 활동에 알림을 건다. 이미 걸었으면 그대로다. 링크로만 열리는 활동에도 걸 수 있다(활동 페이지에 단추가 있다).
     * @throws NotFoundException 없는 활동이거나 그 회원에게 열리지 않을 때(숨김 · 연 사람 탈퇴)
     * @throws ConflictException 모집 예정이 아닐 때(RECRUITMENT_NOT_UPCOMING)
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(NotFoundException::class, ConflictException::class, AuthenticationFailedException::class)
    fun set(user: User, activityId: ActivityId) {
        val activity = activityService.get(activityId, user)
        if (activity.recruitmentStatus != RecruitmentStatus.UPCOMING) {
            throw ConflictException(
                "모집 예정인 활동에만 알림을 걸 수 있습니다",
                "Recruitment not upcoming: $activityId",
                "RECRUITMENT_NOT_UPCOMING",
            )
        }
        recruitmentAlertRepository.save(user.id, activityId, OffsetDateTime.now(ZoneOffset.UTC))
    }

    // 건 알림을 푼다. 걸지 않았어도(이미 보냈거나 활동이 없어도) 조용히 끝낸다
    fun unset(userId: UserId, activityId: ActivityId) {
        recruitmentAlertRepository.delete(userId, activityId)
    }

    // activityIds 가운데 그 회원이 알림을 건 활동(발견 목록의 줄, 활동 페이지의 단추)
    fun alerted(userId: UserId, activityIds: Collection<ActivityId>): Set<ActivityId> =
        if (activityIds.isEmpty()) emptySet() else recruitmentAlertRepository.findAlerted(userId, activityIds)

    /**
     * 그 활동에 알림을 건 회원 수. 누가 걸었는지는 주지 않는다. 운영자이거나 그 활동에서 activity.edit이 있어야 한다.
     * @throws NotFoundException 없는 활동일 때
     * @throws ForbiddenException activity.edit이 없을 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    @Transactional(readOnly = true)
    fun count(user: User, activityId: ActivityId): Int {
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(activityId))
        return recruitmentAlertRepository.count(activityId)
    }

    // 1분마다: 모집 예정이 아니게 된 활동에 건 행을 거둔다. 행을 먼저 지우고(지운 쪽만) 모집 중이 된 활동이면 알림을 남긴다.
    // 지운 뒤 보내기 전에 서버가 죽으면 그 알림은 나가지 않는다(두 번 보내지 않는 쪽을 골랐다). 닫았거나 모집 기간이 없어졌거나
    // 열리지 않는 프로그램(숨김 · 연 사람 탈퇴)의 활동은 보내지 않고 지우기만 한다. 트랜잭션 밖에서 돈다(알림 남기기의 규칙)
    fun sendDue() {
        val now = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)
        val settled = recruitmentAlertRepository.findSettled(now, BATCH_SIZE)
        if (settled.isEmpty()) return
        val activities = activityService.find(settled.map { it.second }, now)
        var sent = 0
        settled.forEach { (userId, activityId) ->
            if (!recruitmentAlertRepository.delete(userId, activityId)) return@forEach
            val activity = activities[activityId]?.takeIf {
                it.recruitmentStatus == RecruitmentStatus.OPEN && it.program.viewable
            } ?: return@forEach
            notificationService.notify(userId, draft(activity))
            sent++
        }
        log.info("Recruitment alerts: settled {}, sent {}", settled.size, sent)
    }

    // 하루 한 번 파기(#22, docs/api/auth.md "보관과 파기"): 탈퇴한 지 30일 지난 계정이 건 알림
    fun destroyWithdrawn(at: OffsetDateTime) {
        val destroyed = recruitmentAlertRepository.deleteOfUsersWithdrawnBefore(at - Retention.WITHDRAWN_CONTENT)
        log.info("Retention recruitment alerts: destroyed {}", destroyed)
    }

    private fun draft(activity: ActivityView) = NotificationDraft(
        type = NotificationType.RECRUITMENT_OPENED,
        subject = activity.activity.name,
        message = "${activity.activity.name} 모집이 시작됐어요",
        pushTitle = activity.activity.name,
        pushBody = "모집이 시작됐어요",
        activityId = activity.activity.id,
        iconUrl = activity.program.host?.logoUrl,
        thumbnailUrl = activity.program.program.cover?.url,
    )

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        const val BATCH_SIZE = 500 // 한 번에 거두는 행. 남은 행은 다음 분에 거둔다
    }
}
