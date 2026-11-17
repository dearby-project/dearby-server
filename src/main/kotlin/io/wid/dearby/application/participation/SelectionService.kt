package io.wid.dearby.application.participation

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.notification.NotificationDraft
import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.application.participation.required.ParticipationRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.JoinMode
import io.wid.dearby.domain.activity.StageDefinition
import io.wid.dearby.domain.activity.StageId
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.activity.TrackMode
import io.wid.dearby.domain.activity.TrackTarget
import io.wid.dearby.domain.activity.groupOfTrack
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.notification.NotificationType
import io.wid.dearby.domain.participation.Announced
import io.wid.dearby.domain.participation.AnnouncementOutcome
import io.wid.dearby.domain.participation.ApprovalStatus
import io.wid.dearby.domain.participation.Participation
import io.wid.dearby.domain.participation.ResultNotice
import io.wid.dearby.domain.participation.StageOutcome
import io.wid.dearby.domain.participation.announce
import io.wid.dearby.domain.participation.mark
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID

// 선발 결과 발표(docs/api/participation.md "선발 결과 발표"): 결과를 알리는 방식, 단계마다의 합격 · 불합격 표시와 발표, 승인 · 거절의 알림.
// 쓰기는 트랜잭션(TransactionTemplate) 안에서 활동 행을 신청 · 결정과 같은 잠금으로 잡고 하고, 알림(SELECTION_RESULT)은 트랜잭션을 끝낸 뒤 남긴다
// (알림 남기기의 규칙: 트랜잭션 밖에서 부른다)
@Service
class SelectionService(
    private val participationRepository: ParticipationRepository,
    private val participationService: ParticipationService,
    private val activityService: ActivityService,
    private val authorityService: AuthorityService,
    private val notificationService: NotificationService,
    private val transactionTemplate: TransactionTemplate,
    private val attendanceService: AttendanceService,
) {

    /**
     * 결과를 알리는 방식과 선발 단계. 운영자이거나 그 활동에서 participant.view · participant.decide · activity.edit 가운데 하나가 있어야 한다.
     * @throws NotFoundException 없는 활동일 때
     * @throws ForbiddenException 권한이 없을 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    fun settings(user: User, activityId: ActivityId): SelectionSettings {
        val scope = Scope.activity(activityId)
        val permitted = listOf(Permission.PARTICIPANT_VIEW, Permission.PARTICIPANT_DECIDE)
            .any { authorityService.allows(user, it, scope) }
        if (!permitted) authorityService.require(user, Permission.ACTIVITY_EDIT, scope)
        val activity = activityOf(activityId).activity
        return SelectionSettings(participationRepository.findResultNotice(activityId), activity.stages)
    }

    /**
     * 결과를 알리는 방식을 바꾼다. 운영자이거나 activity.edit이 있어야 한다. 앱에서 신청받는 활동에만 둔다.
     * 바꿔도 해 둔 표시는 그대로다(바로 알림으로 바꾼 뒤의 표시부터 바로 발표된다).
     * @throws ConflictException 앱 참여 활동이 아닐 때(NOT_APP_JOIN)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class)
    fun setResultNotice(user: User, activityId: ActivityId, resultNotice: ResultNotice): SelectionSettings {
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(activityId))
        val activity = inTransaction {
            val activity = activityService.lockForJoining(activityId)
            requireAppJoin(activity)
            participationRepository.saveResultNotice(activityId, resultNotice)
            activity
        }
        return SelectionSettings(resultNotice, activity.stages)
    }

    /**
     * 그 단계(stageId, 단계를 적지 않은 활동은 null)에 있는 지원자들에게 합격 · 불합격을 표시하거나 지운다(outcome null).
     * 운영자이거나 participant.decide가 있어야 한다. 바로 알림인 활동은 표시가 곧 발표다(합격 · 불합격만, 지우기는 발표할 것이 없다).
     * 한 사람이라도 걸리면 아무것도 바뀌지 않는다.
     * @throws NotFoundException 없는 활동, 신청이 없는 사람(APPLICATION_NOT_FOUND)
     * @throws ConflictException 앱 참여 활동이 아닐 때(NOT_APP_JOIN), 그 단계에 있는 대기 중인 지원자가 아닐 때(NOT_AT_STAGE),
     *   바로 알림에서 정원을 넘길 때(FULL)
     * @throws InvalidInputException 이 활동의 단계가 아닌 stageId, 단계를 적은 활동에서 stageId가 없을 때, 같은 사람을 두 번
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class, InvalidInputException::class)
    fun mark(user: User, activityId: ActivityId, stageId: StageId?, marks: List<Mark>): List<ApplicantView> {
        authorityService.require(user, Permission.PARTICIPANT_DECIDE, Scope.activity(activityId))
        if (marks.map { it.userId }.toSet().size != marks.size) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: marks")
        }
        val (activity, changed, announced) = inTransaction {
            val activity = activityService.lockForJoining(activityId)
            requireAppJoin(activity)
            val key = stageKey(activity, stageId)
            val at = now()
            val immediate = participationRepository.findResultNotice(activityId) == ResultNotice.IMMEDIATE
            // 팀으로 지원한 지원자는 팀 단위다(계약 "선발 단계와 결과 발표도 팀 단위입니다"): 한 팀원에게 한 표시는 대기 중인 팀원 모두에게
            val applications = participationRepository.findApplications(activityId, forUpdate = false)
            val expanded = marks.flatMap { mark ->
                val teamId = applications.firstOrNull { it.userId == mark.userId }?.teamId
                    ?: return@flatMap listOf(mark)
                applications.filter { it.teamId == teamId && it.application?.status == ApprovalStatus.PENDING }
                    .map { Mark(it.userId, mark.outcome) }.ifEmpty { listOf(mark) }
            }.distinctBy { it.userId }
            val marked = expanded.map { mark ->
                val current = participationRepository.findForUpdate(mark.userId, activityId)
                    ?.takeIf { it.application != null } ?: throw applicationNotFound(activityId, mark.userId)
                current.mark(activity, key, mark.outcome, user.id, at)
            }
            val announced = if (immediate) {
                marked.mapNotNull { it.announce(activity, key, user.id, at) }
            } else {
                emptyList()
            }
            requireSeats(activity, announced)
            val saved = marked.map { participation ->
                announced.firstOrNull { it.participation.userId == participation.userId }?.participation
                    ?: participation
            }
            saved.forEach { participationRepository.save(it, at) }
            Triple(activity, saved, announced)
        }
        notifyAll(activity, announced)
        return applicantViews(activity, changed)
    }

    /**
     * 그 단계(stageId)에 해 둔 표시를 한꺼번에 발표한다(계약 "결과 발표"). trackIds가 있으면 그 대상(일정그룹과 같은 읽는 법)의 지원자만이다
     * (계약 "결과 발표는 트랙마다, 단계마다 따로 합니다"). 표시하지 않은 지원자는 그 단계에 남는다. 여러 번 할 수 있다.
     * 운영자이거나 participant.decide가 있어야 한다.
     * @throws ConflictException 앱 참여 활동이 아닐 때(NOT_APP_JOIN), 확정되는 수가 정원을 넘을 때(FULL, 아무것도 발표하지 않는다)
     * @throws InvalidInputException 이 활동의 단계가 아닌 stageId, 단계를 적은 활동에서 stageId가 없을 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class, InvalidInputException::class)
    fun announce(user: User, activityId: ActivityId, stageId: StageId?, trackIds: List<TrackId>): AnnouncementSummary {
        authorityService.require(user, Permission.PARTICIPANT_DECIDE, Scope.activity(activityId))
        val (activity, announced) = inTransaction {
            val activity = activityService.lockForJoining(activityId)
            val at = now()
            val announced = plan(activity, stageId, trackIds, user, at, forUpdate = true)
            requireSeats(activity, announced)
            announced.forEach { participationRepository.save(it.participation, at) }
            activity to announced
        }
        notifyAll(activity, announced)
        return AnnouncementSummary(
            advanced = announced.count { it.outcome == AnnouncementOutcome.ADVANCED },
            confirmed = announced.count { it.outcome == AnnouncementOutcome.CONFIRMED },
            rejected = announced.count { it.outcome == AnnouncementOutcome.REJECTED },
        )
    }

    /**
     * 발표하면 어떻게 되는지 미리 센다(announce와 같은 규칙, 저장 · 알림 없음). 정원을 넘으면 overCapacity가 true다(발표하면 409 FULL).
     * 운영자이거나 그 활동에서 participant.view · participant.decide 가운데 하나가 있어야 한다.
     * @throws ConflictException 앱 참여 활동이 아닐 때(NOT_APP_JOIN)
     * @throws InvalidInputException 이 활동의 단계가 아닌 stageId, 단계를 적은 활동에서 stageId가 없을 때, 이 활동의 항목이 아닌 trackIds
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class, InvalidInputException::class)
    fun preview(user: User, activityId: ActivityId, stageId: StageId?, trackIds: List<TrackId>): AnnouncementPreview {
        val scope = Scope.activity(activityId)
        if (!authorityService.allows(user, Permission.PARTICIPANT_VIEW, scope)) {
            authorityService.require(user, Permission.PARTICIPANT_DECIDE, scope)
        }
        val activity = activityOf(activityId).activity
        val announced = plan(activity, stageId, trackIds, user, now(), forUpdate = false)
        val confirming = announced.filter {
            it.outcome == AnnouncementOutcome.CONFIRMED
        }.map { it.participation.userId }
        val capacity = activity.joining.capacity
        val approved = approvedOthers(activity.id, confirming)
        val tracks = trackSeats(activity, announced)
        return AnnouncementPreview(
            advanced = announced.count { it.outcome == AnnouncementOutcome.ADVANCED },
            confirmed = confirming.size,
            rejected = announced.count { it.outcome == AnnouncementOutcome.REJECTED },
            overCapacity = capacity != null && confirming.isNotEmpty() && approved + confirming.size > capacity,
            capacity = capacity,
            approvedAfter = approved + confirming.size,
            overTrackCapacity = tracks.any { it.over },
            tracks = tracks,
        )
    }

    // 정원을 둔 트랙마다(묶음 · 항목 순서) 발표 뒤 확정된 수(docs/api/activity.md "트랙 설정"). over는 이번에 그 트랙으로 확정되는 사람이 있고
    // 발표 뒤 수가 정원을 넘는 것이다(발표하면 409 TRACK_FULL)
    private fun trackSeats(activity: Activity, announced: List<Announced>): List<TrackSeats> {
        val limited = activity.trackGroups.filter { it.mode == TrackMode.APPLY }.flatMap { it.tracks }
            .filter { it.capacity != null }
        if (limited.isEmpty()) return emptyList()
        val confirming = announced.filter { it.outcome == AnnouncementOutcome.CONFIRMED }.map { it.participation }
        val confirmingIds = confirming.map { it.userId }.toSet()
        val others = participationRepository.findApplications(activity.id, forUpdate = false)
            .filter { it.application?.status == ApprovalStatus.APPROVED && it.userId !in confirmingIds }
        return limited.map { track ->
            val adding = confirming.count { track.id in it.trackIds }
            val after = others.count { track.id in it.trackIds } + adding
            TrackSeats(
                track.id,
                checkNotNull(track.capacity),
                after,
                adding > 0 && after > checkNotNull(track.capacity),
            )
        }
    }

    // 발표할 것: 그 단계(stageId)에 표시를 해 둔 대상(trackIds) 지원자마다 발표한 결과. 저장하지 않는다
    private fun plan(
        activity: Activity,
        stageId: StageId?,
        trackIds: List<TrackId>,
        user: User,
        at: OffsetDateTime,
        forUpdate: Boolean,
    ): List<Announced> {
        requireAppJoin(activity)
        val key = stageKey(activity, stageId)
        val target = TrackTarget(trackIds.distinct())
        val groupOf = activity.groupOfTrack()
        if (trackIds.any { it !in groupOf }) throw InvalidInputException("요청 값이 올바르지 않습니다: trackIds")
        return participationRepository.findApplications(activity.id, forUpdate = forUpdate)
            .filter { target.matches(it.trackIds.toSet(), groupOf) }
            .mapNotNull { it.announce(activity, key, user.id, at) }
    }

    // 확정되는 사람(confirming)을 뺀 지금 승인된 수
    private fun approvedOthers(activityId: ActivityId, confirming: List<UserId>): Int =
        participationRepository.findApplications(activityId, forUpdate = false)
            .count { it.application?.status == ApprovalStatus.APPROVED && it.userId !in confirming }

    /**
     * 팀 단위 승인 · 거절(docs/api/team.md "팀의 선발"): 그 팀으로 낸 신청을 한꺼번에 바꾼다. 정원은 사람 수로 센다. 바뀐 팀원마다 알린다.
     * @throws ConflictException 정원이 찼을 때(FULL, TRACK_FULL, 아무것도 바뀌지 않는다)
     */
    fun decideTeam(
        user: User,
        activityId: ActivityId,
        memberIds: List<UserId>,
        status: ApprovalStatus,
    ): List<ApplicantView> {
        val decisions = inTransaction {
            memberIds.map { participationService.decide(user, activityId, it, status, asTeam = true) }
        }
        val changed = decisions.filter { it.changed }
        if (changed.isNotEmpty()) {
            val activity = activityOf(activityId)
            val outcome = if (status ==
                ApprovalStatus.APPROVED
            ) {
                AnnouncementOutcome.CONFIRMED
            } else {
                AnnouncementOutcome.REJECTED
            }
            changed.forEach {
                notificationService.notify(
                    it.participation.userId,
                    draft(activity, it.participation, outcome, null, null),
                )
            }
        }
        return decisions.map { it.applicant }
    }

    /**
     * 승인 · 거절(바로 결정, 지금까지의 PUT …/approval). 바뀌었으면 지원자에게 알린다(계약 "바로 알림").
     */
    fun decide(user: User, activityId: ActivityId, applicantId: UserId, status: ApprovalStatus): ApplicantView {
        val decision = inTransaction { participationService.decide(user, activityId, applicantId, status) }
        // 참여 확인 요청(지난 참여)의 확인은 선발 결과가 아니라 참여 확인 결과로 알린다(docs/api/participation.md "지난 활동 추가")
        if (decision.changed && decision.participation.application?.confirmationRequest == true) {
            attendanceService.notifyDecided(decision.participation)
            return decision.applicant
        }
        if (decision.changed) {
            val activity = activityOf(activityId)
            val outcome = if (status == ApprovalStatus.APPROVED) {
                AnnouncementOutcome.CONFIRMED
            } else {
                AnnouncementOutcome.REJECTED
            }
            notificationService.notify(applicantId, draft(activity, decision.participation, outcome, null, null))
        }
        return decision.applicant
    }

    // 확정되는 수가 정원을 넘지 않는지(계약 "마지막 단계에서 합격으로 표시한 수가 정원을 넘으면 발표할 수 없습니다")
    private fun requireSeats(activity: Activity, announced: List<Announced>) {
        requireTrackSeats(activity, announced)
        val capacity = activity.joining.capacity ?: return
        val confirming = announced.filter {
            it.outcome == AnnouncementOutcome.CONFIRMED
        }.map { it.participation.userId }
        if (confirming.isEmpty()) return
        val approved = approvedOthers(activity.id, confirming)
        if (approved + confirming.size > capacity) {
            throw ConflictException(
                "정원을 넘어 발표할 수 없습니다",
                "Full: ${activity.id} ${approved + confirming.size}/$capacity",
                "FULL",
            )
        }
    }

    // 트랙별 정원(docs/api/activity.md "트랙 설정"): 확정되는 사람의 트랙이 정원을 넘으면 아무것도 발표하지 않는다
    private fun requireTrackSeats(activity: Activity, announced: List<Announced>) {
        val over = trackSeats(activity, announced).firstOrNull { it.over } ?: return
        throw ConflictException(
            "정원이 찬 트랙입니다: ${over.trackId}",
            "Track full: ${activity.id} ${over.trackId} ${over.approvedAfter}/${over.capacity}",
            "TRACK_FULL",
            mapOf(
                "trackId" to over.trackId,
                "trackName" to activity.trackGroups.flatMap { it.tracks }.firstOrNull { it.id == over.trackId }?.name,
            ),
        )
    }

    private fun applicantViews(activity: Activity, participations: List<Participation>): List<ApplicantView> {
        val applicants = participationRepository.findApplicants(activity.id).associateBy { it.userId }
        return participations.mapNotNull { participation ->
            applicants[participation.userId]?.let { participationService.applicantView(it, activity, participation) }
        }
    }

    private fun notifyAll(activity: Activity, announced: List<Announced>) {
        if (announced.isEmpty()) return
        val view = activityOf(activity.id)
        announced.forEach {
            notificationService.notify(
                it.participation.userId,
                draft(
                    view,
                    it.participation,
                    it.outcome,
                    it.stage.stageId,
                    it.next.takeIf { _ -> it.outcome == AnnouncementOutcome.ADVANCED },
                ),
            )
        }
    }

    // 알림 글(계약 "결과를 알릴 때 합격한 트랙을 함께 적습니다"): 단계 통과는 단계 이름과 다음 단계, 확정은 그 사람의 트랙, 거절은 결과가 나왔다는 것
    private fun draft(
        view: ActivityView,
        participation: Participation,
        outcome: AnnouncementOutcome,
        stageId: StageId?,
        next: io.wid.dearby.domain.participation.DecisionStage?,
    ): NotificationDraft {
        val activity = view.activity
        val name = activity.name
        val stageName = activity.stages.firstOrNull { it.id == stageId }?.name
        val tracks = activity.trackGroups.filter { it.mode != TrackMode.PICK }
            .flatMap { group -> group.tracks.filter { it.id in participation.trackIds } }
            .joinToString(" · ") { it.name }
        val (message, body) = when (outcome) {
            AnnouncementOutcome.ADVANCED -> {
                val passed = "${stageName ?: "선발"} 단계를 통과했어요"
                val then = next?.name?.let { " 다음은 $it 단계예요" }.orEmpty()
                "$name $passed.$then" to passed
            }

            AnnouncementOutcome.CONFIRMED -> {
                val target = if (tracks.isEmpty()) name else "$name $tracks"
                "${target}에 합격했어요" to (if (tracks.isEmpty()) "합격했어요" else "${tracks}에 합격했어요")
            }

            AnnouncementOutcome.REJECTED -> "$name 선발 결과가 나왔어요" to "선발 결과가 나왔어요"
        }
        val data = buildMap {
            put("result", outcome.name)
            stageId?.let { put("stageId", it.toString()) }
            next?.stageId?.let { put("nextStageId", it.toString()) }
        }
        return NotificationDraft(
            type = NotificationType.SELECTION_RESULT,
            subject = name,
            message = message,
            pushTitle = name,
            pushBody = body,
            activityId = activity.id,
            iconUrl = view.program.host?.logoUrl,
            thumbnailUrl = view.program.program.cover?.url,
            data = data,
        )
    }

    // 결과를 붙이는 단계의 키: 적은 단계의 id, 단계를 적지 않은 활동은 활동 id(그때 stageId는 null이어야 한다)
    private fun stageKey(activity: Activity, stageId: StageId?): UUID = when {
        activity.stages.isEmpty() && stageId == null -> activity.id
        stageId != null && activity.stages.any { it.id == stageId } -> stageId
        else -> throw InvalidInputException("요청 값이 올바르지 않습니다: stageId")
    }

    private fun requireAppJoin(activity: Activity) {
        if (activity.joining.mode == JoinMode.EXTERNAL) {
            throw ConflictException(
                "앱에서 신청받는 활동이 아닙니다",
                "Selection on external activity: ${activity.id}",
                "NOT_APP_JOIN",
            )
        }
    }

    private fun activityOf(activityId: ActivityId): ActivityView =
        activityService.find(listOf(activityId), seoulNow())[activityId]
            ?: throw NotFoundException("활동을 찾을 수 없습니다", "Activity not found: $activityId")

    private fun <T> inTransaction(block: () -> T): T = transactionTemplate.execute { block() } as T

    private fun applicationNotFound(activityId: ActivityId, userId: UserId) =
        NotFoundException("신청을 찾을 수 없습니다", "Application not found: $activityId $userId", "APPLICATION_NOT_FOUND")

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private fun seoulNow() = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}

// 결과를 알리는 방식과 선발 단계(공통 과정의 순서와 이름. 비어 있으면 단계가 하나다)
data class SelectionSettings(val resultNotice: ResultNotice, val stages: List<StageDefinition>)

// 표시 하나: 그 지원자와 결과(null이면 표시를 지운다)
data class Mark(val userId: UserId, val outcome: StageOutcome?)

// 한꺼번에 발표한 수: 다음 단계로 넘어감, 확정, 거절
data class AnnouncementSummary(val advanced: Int, val confirmed: Int, val rejected: Int)

// 발표 미리 보기: 발표하면 넘어갈 · 확정될 · 거절될 수, 정원을 넘는지, 정원(없으면 null), 발표 뒤 승인된 수
data class AnnouncementPreview(
    val advanced: Int,
    val confirmed: Int,
    val rejected: Int,
    val overCapacity: Boolean,
    val capacity: Int?,
    val approvedAfter: Int,
    val overTrackCapacity: Boolean, // 정원을 둔 트랙 가운데 넘는 것이 있다(발표하면 409 TRACK_FULL)
    val tracks: List<TrackSeats>, // 정원을 둔 트랙마다
)

// 발표 미리 보기의 트랙 하나: 트랙, 정원, 발표 뒤 확정된 수, 넘는지
data class TrackSeats(val trackId: TrackId, val capacity: Int, val approvedAfter: Int, val over: Boolean)
