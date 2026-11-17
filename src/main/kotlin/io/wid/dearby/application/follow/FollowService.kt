package io.wid.dearby.application.follow

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.follow.required.FollowRecipient
import io.wid.dearby.application.follow.required.FollowRepository
import io.wid.dearby.application.notification.NotificationDraft
import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.application.organization.OrganizationDetail
import io.wid.dearby.application.organization.OrganizationService
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.application.program.ProgramView
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.notification.NotificationType
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.user.User
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

// 조직 · 시리즈 팔로우(docs/api/follow.md, 계약 02 "팔로우"). organization · program(팔로우할 곳 읽기), activity(알림에 쓸 활동 읽기),
// notification(새 모집 알림 NEW_RECRUITMENT)을 한 방향으로 부르고 그쪽은 이 도메인을 모른다. 추천(recommendation)이 팔로우한 곳을 읽으려고
// 이 도메인을 부른다(한 방향). 누가 팔로우했는지는 아무에게도 주지 않고 수만 준다
@Service
class FollowService(
    private val followRepository: FollowRepository,
    private val organizationService: OrganizationService,
    private val programService: ProgramService,
    private val activityService: ActivityService,
    private val notificationService: NotificationService,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 조직을 팔로우한다. 이미 했으면 그대로다. 확인된 조직만 된다.
     * @throws NotFoundException 없는 조직 · 미확인 조직일 때
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(NotFoundException::class, AuthenticationFailedException::class)
    fun followOrganization(user: User, organizationId: OrganizationId): FollowState {
        organizationService.get(organizationId)
        followRepository.saveOrganization(user.id, organizationId, OffsetDateTime.now(ZoneOffset.UTC))
        return organizationState(organizationId, user.id)
    }

    // 조직 팔로우를 푼다. 하지 않았어도 조용히 끝낸다
    fun unfollowOrganization(userId: UserId, organizationId: OrganizationId) =
        followRepository.deleteOrganization(userId, organizationId)

    /**
     * 시리즈(프로그램)를 팔로우한다. 이미 했으면 그대로다. 링크로만 여는 시리즈도 된다(그 회원에게 열리는 시리즈면).
     * @throws NotFoundException 없는 프로그램이거나 그 회원에게 열리지 않을 때(숨김 · 연 사람 탈퇴)
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(NotFoundException::class, AuthenticationFailedException::class)
    fun followProgram(user: User, programId: ProgramId): FollowState {
        programService.get(programId, user)
        followRepository.saveProgram(user.id, programId, OffsetDateTime.now(ZoneOffset.UTC))
        return programState(programId, user.id)
    }

    fun unfollowProgram(userId: UserId, programId: ProgramId) = followRepository.deleteProgram(userId, programId)

    // 조직 · 시리즈 페이지의 팔로워 수와 내가 팔로우했는지(비로그인이면 following은 null)
    @Transactional(readOnly = true)
    fun organizationState(organizationId: OrganizationId, viewer: UserId?) = FollowState(
        followRepository.countOrganization(organizationId),
        viewer?.let { followRepository.followsOrganization(it, organizationId) },
    )

    @Transactional(readOnly = true)
    fun programState(programId: ProgramId, viewer: UserId?) = FollowState(
        followRepository.countProgram(programId),
        viewer?.let { followRepository.followsProgram(it, programId) },
    )

    // 내가 팔로우한 조직 · 시리즈(최근 순). 지금은 열리지 않는 것(미확인이 된 조직, 숨긴 시리즈)은 빼고 준다(팔로우 행은 남는다)
    fun mine(user: User): MyFollows {
        val organizations = followRepository.findOrganizations(user.id)
        val programs = followRepository.findPrograms(user.id)
        val organizationViews = organizationService.findDetails(organizations.map { it.first })
        val programViews = programService.find(programs.map { it.first }, seoulNow())
        return MyFollows(
            organizations.mapNotNull { (id, at) ->
                organizationViews[id]?.takeIf {
                    it.organization.organization.verified
                }?.let { FollowedOrganization(it, at) }
            },
            programs.mapNotNull { (id, at) ->
                programViews[id]?.takeIf { programService.opensTo(it, user) }?.let { FollowedProgram(it, at) }
            },
        )
    }

    // 추천에 쓰는 팔로우한 조직 · 시리즈
    fun followed(userId: UserId): Followed = Followed(
        followRepository.findOrganizations(userId).mapTo(HashSet()) { it.first },
        followRepository.findPrograms(userId).mapTo(HashSet()) { it.first },
    )

    // 1분마다(RecruitmentAlertScheduler가 "열리면 알림"보다 먼저 부른다): 모집이 열린 지 하루가 안 된 활동마다 한 번, 그 시리즈와
    // 여는 · 등록된 조직의 팔로워에게 새 모집 알림을 남긴다. "열리면 알림"을 건 회원은 빼서 그쪽 알림 하나만 받는다(그 행은 같은 실행의
    // 뒤에서 지워지므로 먼저 돌아야 한다). 보낸 기록을 먼저 넣고(넣은 쪽만) 보낸다. 서버가 하루 넘게 꺼져 있던 동안 열린 활동은 보내지 않는다.
    // 트랜잭션 밖에서 돈다(알림 남기기의 규칙)
    fun sendDue() {
        val now = seoulNow()
        val due = followRepository.findDueActivities(now, now.minus(WINDOW), BATCH_SIZE)
        if (due.isEmpty()) return
        val activities = activityService.find(due, now)
        var sent = 0
        due.forEach { activityId ->
            if (!followRepository.markNotified(activityId, OffsetDateTime.now(ZoneOffset.UTC))) return@forEach
            val activity = activities[activityId]?.takeIf {
                it.recruitmentStatus == RecruitmentStatus.OPEN && it.program.viewable
            } ?: return@forEach
            followRepository.findRecipients(activityId).forEach { recipient ->
                notificationService.notify(recipient.userId, draft(activity, recipient))
                sent++
            }
        }
        log.info("Follow recruitment notices: activities {}, sent {}", due.size, sent)
    }

    // 하루 한 번 파기(#22, docs/api/auth.md "보관과 파기"): 탈퇴한 지 30일 지난 계정의 팔로우
    fun destroyWithdrawn(at: OffsetDateTime) {
        val destroyed = followRepository.deleteOfUsersWithdrawnBefore(at - Retention.WITHDRAWN_CONTENT)
        log.info("Retention follows: destroyed {}", destroyed)
    }

    // 시리즈를 팔로우했으면 시리즈 이름으로, 아니면 팔로우한 조직 이름으로 쓴다
    private fun draft(activity: ActivityView, recipient: FollowRecipient): NotificationDraft {
        val name = activity.activity.name
        val program = activity.program.program
        val byProgram = recipient.followsProgram || recipient.organizationName == null
        val subject = if (byProgram) program.name else recipient.organizationName!!
        val message = if (byProgram) "${program.name}의 새 모집이 시작됐어요: $name" else "${subject}에서 $name 모집을 시작했어요"
        return NotificationDraft(
            type = NotificationType.NEW_RECRUITMENT,
            subject = subject,
            message = message,
            pushTitle = subject,
            pushBody = "$name 모집이 시작됐어요",
            activityId = activity.activity.id,
            iconUrl = activity.program.host?.logoUrl,
            thumbnailUrl = program.cover?.url,
            data = buildMap {
                put("followed", if (byProgram) "PROGRAM" else "ORGANIZATION")
                put("programId", program.id.toString())
                recipient.organizationId?.let { put("organizationId", it.toString()) }
            },
        )
    }

    private fun seoulNow() = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        val WINDOW: Duration = Duration.ofDays(1) // 모집이 열린 뒤 이 안에서만 보낸다(배포 · 장애로 늦어도 옛 활동을 몰아 보내지 않게)
        const val BATCH_SIZE = 200 // 한 번에 보는 활동. 남은 것은 다음 분에 본다
    }
}

// 팔로워 수와 내가 팔로우했는지(비로그인이면 null)
data class FollowState(val followerCount: Int, val following: Boolean?)

data class FollowedOrganization(val organization: OrganizationDetail, val followedAt: OffsetDateTime)

data class FollowedProgram(val program: ProgramView, val followedAt: OffsetDateTime)

data class MyFollows(val organizations: List<FollowedOrganization>, val programs: List<FollowedProgram>)

data class Followed(val organizations: Set<OrganizationId>, val programs: Set<ProgramId>)
