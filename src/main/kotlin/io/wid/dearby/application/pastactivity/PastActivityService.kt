package io.wid.dearby.application.pastactivity

import io.wid.dearby.application.activity.ActivityDraft
import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.notification.NotificationDraft
import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.application.organization.OrganizationService
import io.wid.dearby.application.participation.AttendanceService
import io.wid.dearby.application.participation.OrganizationRef
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.participation.PersonalRecordView
import io.wid.dearby.application.pastactivity.required.PastActivityRepository
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.program.ProgramDraft
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.Joining
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.notification.Notification
import io.wid.dearby.domain.notification.NotificationType
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.pastactivity.PastActivityDraft
import io.wid.dearby.domain.pastactivity.PastActivityRequest
import io.wid.dearby.domain.pastactivity.PastActivityRequestStatus
import io.wid.dearby.domain.pastactivity.PersonalRecordState
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.program.ProgramIntro
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID

// 목록에 없는 지난 활동의 등록 요청(docs/api/participation.md "지난 활동 추가", 계약 05 "지난 활동 추가"). 회원이 적으면 곧바로 개인 기록이 되고,
// 운영자가 수집한 활동으로 만들거나 이미 있는 활동에 이으면 그 회원의 참가 기록("참여했어요"와 같다, ParticipationService.attendForLink)이
// 대신한다. 반려하면 개인 기록으로 남는다. participation · activity · program · organization · profile을 한 방향으로 부른다
@Service
@Suppress("TooManyFunctions") // 공개 함수 하나가 쓰임새 하나다(회원 넷, 운영자 넷)
class PastActivityService(
    private val pastActivityRepository: PastActivityRepository,
    private val participationService: ParticipationService,
    private val activityService: ActivityService,
    private val programService: ProgramService,
    private val organizationService: OrganizationService,
    private val profileService: ProfileService,
    private val transactionTemplate: TransactionTemplate,
    private val attendanceService: AttendanceService,
    private val notificationService: NotificationService,
) {

    /**
     * 회원이 적는다. 곧바로 그 회원의 활동 기록에 개인 기록으로 나온다.
     * @throws NotFoundException 고른 조직이 없을 때
     * @throws InvalidInputException 값이 규칙에 맞지 않을 때
     */
    @Throws(NotFoundException::class, InvalidInputException::class)
    @Transactional
    fun request(user: User, draft: PastActivityDraft): PersonalRecordView {
        val request = PastActivityRequest.request(UUID.randomUUID(), user.id, draft, chosenName(draft), now())
        pastActivityRepository.save(request)
        return personal(request)
    }

    // 내 요청 전부(이어진 것 · 반려된 것 포함), 최근에 적은 순
    @Transactional(readOnly = true)
    fun mine(user: User): List<PastActivityView> {
        val requests = pastActivityRepository.findByUser(user.id)
        val activities = activities(requests.map { it.first })
        return requests.map { (request, organization) ->
            PastActivityView(request, organization, request.activityId?.let(activities::get), null)
        }
    }

    /**
     * 회원이 고친다(이어지지 않은 내 요청만).
     * @throws NotFoundException 없거나 남의 요청(PAST_ACTIVITY_NOT_FOUND), 고른 조직이 없을 때
     * @throws ConflictException 이미 활동에 이어졌을 때(PAST_ACTIVITY_LINKED)
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    @Transactional
    fun edit(user: User, id: UUID, draft: PastActivityDraft): PersonalRecordView {
        val current = mineForUpdate(user, id)
        val edited = current.edited(draft, chosenName(draft), now())
        pastActivityRepository.save(edited)
        return personal(edited)
    }

    // 회원이 지운다(이어진 요청을 지워도 그 활동의 참가 기록은 남는다). 없거나 남의 요청이어도 조용히 끝낸다
    @Transactional
    fun delete(user: User, id: UUID) {
        val current = pastActivityRepository.find(id, forUpdate = true)?.takeIf { it.userId == user.id } ?: return
        pastActivityRepository.delete(current.id)
    }

    /**
     * 운영자 목록: status(없으면 모두)인 요청을 적은 순(대기 순)으로 한 쪽. 탈퇴한 회원의 요청은 뺀다.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true)
    fun list(status: PastActivityRequestStatus?, page: Int, size: Int): PastActivityPage {
        if (page < 0) throw InvalidInputException("요청 값이 올바르지 않습니다: page")
        if (size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        val (requests, total) = pastActivityRepository.findPage(status, page.toLong() * size, size)
        return PastActivityPage(views(requests), total)
    }

    /**
     * 운영자가 요청들을 이미 있는 활동에 잇는다(같은 활동에 대한 여러 회원의 요청을 한 번에). 요청마다 그 회원의 참가 기록이 "참여했어요"와
     * 같아진다: 수집한 활동이면 참가 확정 · 수료 본인 기록, 호스트가 연 활동이면 호스트에게 참여 확인 요청. 하나라도 걸리면 아무것도 잇지 않는다.
     * @throws NotFoundException 없는 활동, 없는 요청(PAST_ACTIVITY_NOT_FOUND)
     * @throws ConflictException 이미 이어진 요청(PAST_ACTIVITY_LINKED), 그 회원의 기록이 이을 수 없는 상태(APPLICATION_EXISTS · APPLICATION_REJECTED)
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    fun link(admin: User, requestIds: List<UUID>, activityId: ActivityId): List<PastActivityView> {
        if (requestIds.isEmpty() || requestIds.size > MAX_LINK) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: requestIds")
        }
        val linked = checkNotNull(
            transactionTemplate.execute {
                activityService.lockForRecord(activityId)
                requestIds.distinct().map { id ->
                    val request = pastActivityRepository.find(id, forUpdate = true) ?: throw notFound(id)
                    val linked = request.linked(activityId, admin.id, now())
                    val attended = participationService.attendForLink(request.userId, activityId, request.completed)
                    pastActivityRepository.save(linked)
                    linked to attended
                }
            },
        )
        // 알림은 트랜잭션을 끝낸 뒤: 요청한 회원에게 이어졌다는 것, 호스트가 연 활동이면 호스트에게 참여 확인 요청
        linked.forEach { (request, attended) ->
            notifyResult(request, attended.view.activity, attended.view.pendingConfirmation)
            if (attended.requested) attendanceService.notifyRequested(request.userId, attended.view.activity)
        }
        return views(linked.map { it.first })
    }

    /**
     * 운영자가 요청으로 수집한 활동을 새로 만들고 요청들을 그 활동에 잇는다. 프로그램(시리즈)을 고르면(programId) 그 프로그램에 활동을 더하고,
     * 아니면 조직(organizationId, 없으면 첫 요청이 고른 조직)이 여는 공개 프로그램을 함께 만든다. 비운 값은 첫 요청의 값이다:
     * 이름(프로그램 · 활동), 종류, 기간(시작 달 1일 ~ 끝 달 말일), 링크(활동의 공식 링크). 참여 방식은 바깥 신청이다.
     * @throws InvalidInputException 프로그램도 조직도 정해지지 않을 때(organizationId), 값이 활동 · 프로그램 규칙에 맞지 않을 때
     * @throws NotFoundException 없는 요청 · 프로그램 · 조직
     * @throws ConflictException link와 같다, 그 프로그램에 같은 이름의 활동이 있을 때(ACTIVITY_NAME_TAKEN)
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class, ForbiddenException::class)
    fun createAndLink(admin: User, requestIds: List<UUID>, draft: NewActivityDraft): CreatedActivity {
        // 활동을 만들기 전에 요청을 모두 확인한다(이을 수 없는 요청 때문에 빈 활동이 남지 않게)
        if (requestIds.isEmpty() || requestIds.size > MAX_LINK) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: requestIds")
        }
        val requests = requestIds.map { pastActivityRepository.find(it, forUpdate = false) ?: throw notFound(it) }
        requests.firstOrNull { it.status == PastActivityRequestStatus.LINKED }?.let {
            throw ConflictException(
                "이미 활동에 이어진 기록입니다",
                "Past activity request linked: ${it.id}",
                "PAST_ACTIVITY_LINKED",
            )
        }
        val first = requests.first()
        val name = draft.name ?: first.name
        val programId = draft.programId ?: createProgram(admin, draft, first, name)
        val from = draft.from ?: first.from
        val to = draft.to ?: first.to.takeIf { draft.from == null }
        val activity = activityService.create(
            admin,
            ActivityDraft(
                programId = programId,
                name = name,
                recruitment = MomentRange.UNKNOWN,
                period = MomentRange(Moment(from.atDay(1), null), to?.let { Moment(it.atEndOfMonth(), null) }),
                place = null,
                applyUrl = null,
                officialUrl = draft.url ?: first.url,
                eligibility = emptyList(),
                preferredEligibility = emptyList(),
                fee = null,
                benefits = emptyList(),
                schedules = emptyList(),
                trackGroups = emptyList(),
                scheduleGroups = emptyList(),
                stages = emptyList(),
                joining = Joining.EXTERNAL,
            ),
        )
        return CreatedActivity(activity, link(admin, requestIds, activity.activity.id))
    }

    // 새 활동을 담을 프로그램: 조직(없으면 첫 요청이 고른 조직)이 여는 공개 프로그램. 업로드를 붙이는 쪽이라 트랜잭션 밖에서 부른다(README "upload")
    private fun createProgram(
        admin: User,
        draft: NewActivityDraft,
        first: PastActivityRequest,
        name: String,
    ): ProgramId = programService.create(
        admin,
        ProgramDraft(
            organizationId = draft.organizationId ?: first.organizationId
                ?: throw InvalidInputException("요청 값이 올바르지 않습니다: organizationId"),
            name = draft.programName ?: name,
            kind = draft.kind ?: first.kind,
            description = null,
            brandColor = null,
            cover = null,
            logo = null,
            websiteUrl = null,
            tagIds = emptyList(),
            visibility = null,
            intro = ProgramIntro(emptyList(), emptyList(), emptyList()),
        ),
    ).program.id

    /**
     * 운영자가 반려한다(그 회원의 개인 기록으로 남는다).
     * @throws NotFoundException 없는 요청(PAST_ACTIVITY_NOT_FOUND)
     * @throws ConflictException 대기 중이 아닐 때(PAST_ACTIVITY_DECIDED)
     * @throws InvalidInputException 사유가 500자를 넘을 때
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    fun reject(admin: User, id: UUID, reason: String?): PastActivityView {
        val rejected = checkNotNull(
            transactionTemplate.execute {
                val request = pastActivityRepository.find(id, forUpdate = true) ?: throw notFound(id)
                request.rejected(reason, admin.id, now()).also(pastActivityRepository::save)
            },
        )
        notifyResult(rejected, null, false)
        return views(listOf(rejected)).single()
    }

    // 요청한 회원에게 결과를 알린다(PAST_ACTIVITY_REQUEST_RESULT, 끄는 설정 없음). 이었으면 그 활동(호스트가 연 활동이면 확인을 기다린다는 것),
    // 반려했으면 사유. 트랜잭션 밖에서 부른다
    private fun notifyResult(request: PastActivityRequest, activity: ActivityView?, confirmationRequested: Boolean) {
        val linked = request.status == PastActivityRequestStatus.LINKED && activity != null
        val name = request.name
        val (message, title, body) = if (linked) {
            Triple(
                "$name 기록이 ${activity.activity.name}에 이어졌어요",
                "$name 기록이 이어졌어요",
                if (confirmationRequested) "호스트가 확인하면 참가 확정이 돼요" else "참가 확정으로 바뀌었어요",
            )
        } else {
            Triple(
                "$name 등록 요청이 반려됐어요" + request.reason?.let { ": $it" }.orEmpty(),
                "$name 등록 요청이 반려됐어요",
                request.reason ?: "개인 기록으로 남아 있어요",
            )
        }
        notificationService.notify(
            request.userId,
            NotificationDraft(
                type = NotificationType.PAST_ACTIVITY_REQUEST_RESULT,
                subject = name,
                message = message.take(Notification.MAX_MESSAGE_LENGTH),
                pushTitle = title,
                pushBody = body,
                activityId = activity?.activity?.id.takeIf { linked },
                iconUrl = activity?.program?.host?.logoUrl.takeIf { linked },
                thumbnailUrl = activity?.program?.program?.cover?.url.takeIf { linked },
                data = buildMap {
                    put("pastActivityRequestId", request.id.toString())
                    put("result", request.status.name)
                    if (linked) put("confirmationRequested", confirmationRequested.toString())
                },
            ),
        )
    }

    // 운영자 응답의 요청 한 줄: 고른 조직, 이은 활동, 요청한 회원의 프로필(없거나 탈퇴했으면 null)
    private fun views(requests: List<PastActivityRequest>): List<PastActivityView> {
        val organizations = pastActivityRepository.organizations(requests)
        val activities = activities(requests)
        val profiles = requests.map { it.userId }.distinct()
            .mapNotNull { profileService.findProfile(it) }.associateBy { it.userId }
        return requests.map {
            PastActivityView(
                it,
                it.organizationId?.let(organizations::get),
                it.activityId?.let(activities::get),
                profiles[it.userId],
            )
        }
    }

    private fun activities(requests: List<PastActivityRequest>): Map<ActivityId, ActivityView> =
        activityService.find(requests.mapNotNull { it.activityId }.distinct(), seoulNow())

    private fun personal(request: PastActivityRequest): PersonalRecordView = PersonalRecordView(
        request,
        pastActivityRepository.organizations(listOf(request)).values.firstOrNull(),
        PersonalRecordState.of(request, seoulNow()),
    )

    // 고른 조직의 지금 이름(고르지 않았으면 null). 없거나 미확인 조직이면 404
    private fun chosenName(draft: PastActivityDraft): String? =
        draft.organizationId?.let { organizationService.get(it).organization.organization.name }

    private fun mineForUpdate(user: User, id: UUID): PastActivityRequest =
        pastActivityRepository.find(id, forUpdate = true)?.takeIf { it.userId == user.id } ?: throw notFound(id)

    private fun notFound(id: UUID) =
        NotFoundException("지난 활동 기록을 찾을 수 없습니다", "Past activity request not found: $id", "PAST_ACTIVITY_NOT_FOUND")

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private fun seoulNow() = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        const val MAX_PAGE_SIZE = 100
        const val MAX_LINK = 100
    }
}

// 요청 한 줄: 요청, 고른 조직(지금 이름), 이은 활동(이어졌고 활동이 남아 있으면), 요청한 회원의 프로필(운영자 응답에만)
data class PastActivityView(
    val request: PastActivityRequest,
    val organization: OrganizationRef?,
    val activity: ActivityView?,
    val requester: Profile?,
)

data class PastActivityPage(val items: List<PastActivityView>, val totalCount: Int)

// 운영자가 요청으로 새 활동을 만들 때 바꿀 값. 비우면 첫 요청의 값이다
data class NewActivityDraft(
    val programId: ProgramId?,
    val organizationId: OrganizationId?,
    val programName: String?,
    val name: String?,
    val kind: ProgramKind?,
    val from: YearMonth?,
    val to: YearMonth?,
    val url: String?,
)

// 새로 만든 활동과 이은 요청들
data class CreatedActivity(val activity: ActivityView, val requests: List<PastActivityView>)
