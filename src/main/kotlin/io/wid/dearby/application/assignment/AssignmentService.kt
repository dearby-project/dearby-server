package io.wid.dearby.application.assignment

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.assignment.required.AssignmentRepository
import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.notification.NotificationDraft
import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.application.participation.ConfirmedParticipant
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.participation.ParticipationView
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.JoinMode
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.activity.hidingOtherTracks
import io.wid.dearby.domain.activity.showsTo
import io.wid.dearby.domain.assignment.Assignment
import io.wid.dearby.domain.assignment.AssignmentId
import io.wid.dearby.domain.assignment.Chapter
import io.wid.dearby.domain.assignment.ChapterId
import io.wid.dearby.domain.assignment.Submission
import io.wid.dearby.domain.assignment.SubmissionStatus
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.notification.NotificationType
import io.wid.dearby.domain.participation.ApprovalStatus
import io.wid.dearby.domain.program.ProgramMode
import io.wid.dearby.domain.user.User
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID

// 챕터와 과제(docs/api/assignment.md, 계약 "챕터와 과제"). activity(활동 읽기 · 잠금), participation(확정된 참가자와 그 트랙),
// authority(호스트 판정), notification(알림 남기기)을 한 방향으로 부르고 그쪽은 과제를 모른다. 쓰기는 활동 행을 신청 · 결정과 같은 잠금으로 잡고
// 트랜잭션(TransactionTemplate) 안에서 하고, 알림은 트랜잭션을 끝낸 뒤 남긴다
@Service
@Suppress("TooManyFunctions") // 공개 함수 하나가 쓰임새 하나다
class AssignmentService(
    private val assignmentRepository: AssignmentRepository,
    private val activityService: ActivityService,
    private val participationService: ParticipationService,
    private val authorityService: AuthorityService,
    private val notificationService: NotificationService,
    private val transactionTemplate: TransactionTemplate,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 활동의 챕터(순서대로)와 기간(속한 일정과 과제 가운데 가장 이른 날부터 가장 늦은 날까지). 활동을 볼 수 있는 사람은 누구나 본다.
     * @throws NotFoundException 없는 활동이거나 그 프로그램이 viewer에게 열리지 않을 때
     */
    @Throws(NotFoundException::class)
    fun chapters(activityId: ActivityId, viewer: User?): List<ChapterView> {
        val activity = activityService.get(activityId, viewer).activity
        val chapters = assignmentRepository.findChapters(activityId)
        // 다른 트랙의 일정 가리기(docs/api/activity.md "트랙 설정"): 확정된 참가자에게는 가린 구분에서 내 트랙의 일정 · 과제만 챕터에 싣는다
        val hiding = participationService.hidingFor(viewer, activity) ?: return chapterViews(activity, chapters)
        val shown = activity.hidingOtherTracks(hiding)
        val scheduleIds = shown.allSchedules().map { it.id }.toSet()
        return chapterViews(
            shown,
            chapters.map { chapter -> chapter.copy(scheduleIds = chapter.scheduleIds.filter { it in scheduleIds }) },
        ) { activity.showsTo(it.target, hiding) }
    }

    /**
     * 챕터를 통째로 바꾼다(이름 · 순서 · 속한 일정). 운영자이거나 activity.edit. 프로그램에만 있다(이벤트는 409 NOT_PROGRAM).
     * 지운 챕터의 과제와 일정은 챕터 없이 남는다.
     * @throws InvalidInputException 칸 규칙, 이 활동에 없는 챕터 · 일정 id, 한 일정을 두 챕터에
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class, InvalidInputException::class)
    fun replaceChapters(user: User, activityId: ActivityId, drafts: List<ChapterDraft>): List<ChapterView> {
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(activityId))
        val view = viewOf(activityId)
        requireProgram(view)
        val chapters = inTransaction {
            val activity = activityService.lockForJoining(activityId)
            val known = assignmentRepository.findChapters(activityId).map { it.id }.toSet()
            val chapters = drafts.mapIndexed { index, draft ->
                if (draft.id != null && draft.id !in known) {
                    throw InvalidInputException("요청 값이 올바르지 않습니다: chapters[$index].id")
                }
                Chapter.create(draft.id ?: UUID.randomUUID(), draft.name, draft.scheduleIds.distinct())
            }
            Chapter.requireValidList(activity, chapters)
            assignmentRepository.saveChapters(activityId, chapters, now())
            chapters
        }
        return chapterViews(view.activity, chapters)
    }

    /**
     * 과제 목록. 호스트(운영자, assignment.manage · submission.evaluate · activity.edit 가운데 하나)는 모든 과제와 제출 수를,
     * 확정된 참가자는 자기가 대상인 과제와 내 제출 · 상태를 본다.
     * @throws ConflictException 호스트도 확정된 참가자도 아닐 때(NOT_PARTICIPANT)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    fun list(user: User, activityId: ActivityId): AssignmentList {
        val view = viewOf(activityId)
        val assignments = assignmentRepository.findAll(listOf(activityId))
        val now = seoulNow()
        if (isHost(user, activityId)) {
            val confirmed = participationService.confirmed(activityId)
            val submissions = assignmentRepository.findSubmissions(assignments.map { it.id }, null)
                .groupBy { it.assignmentId }
            return AssignmentList(
                host = true,
                items = assignments.map { assignment ->
                    val targets = targetsOf(view.activity, assignment, confirmed).map { it.applicant.applicant.userId }
                    val submitted = submissions[assignment.id].orEmpty().filter { it.userId in targets }
                    AssignmentView(
                        assignment,
                        null,
                        null,
                        SubmissionCounts(
                            targets = targets.size,
                            submitted = submitted.count { !it.late },
                            late = submitted.count { it.late },
                        ),
                    )
                },
            )
        }
        val mine = myTracks(user.id, activityId)
        val mySubmissions = assignmentRepository.findSubmissions(assignments.map { it.id }, user.id)
            .associateBy { it.assignmentId }
        return AssignmentList(
            host = false,
            items = assignments.filter { it.appliesTo(view.activity, mine) }.map {
                AssignmentView(it, it.statusOf(mySubmissions[it.id], now), mySubmissions[it.id], null)
            },
        )
    }

    /**
     * 과제를 만든다. 운영자이거나 assignment.manage. 앱에서 신청받는 프로그램에만 있다(수집한 활동 · 이벤트에는 없다). 대상 참가자에게 알린다.
     * @throws ConflictException 이벤트(NOT_PROGRAM), 바깥 신청 활동(NOT_APP_JOIN)
     * @throws InvalidInputException 칸 규칙, 그 활동의 항목 · 챕터가 아닐 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class, InvalidInputException::class)
    fun create(user: User, activityId: ActivityId, draft: AssignmentDraft): AssignmentView {
        authorityService.require(user, Permission.ASSIGNMENT_MANAGE, Scope.activity(activityId))
        val view = viewOf(activityId)
        requireProgram(view)
        val assignment = inTransaction {
            val activity = activityService.lockForJoining(activityId)
            requireAppJoin(activity)
            if (assignmentRepository.findAll(listOf(activityId)).size >= Assignment.MAX_COUNT) {
                throw InvalidInputException("요청 값이 올바르지 않습니다: assignments")
            }
            val assignment = draft.build(UUID.randomUUID(), activity)
            assignmentRepository.save(assignment, now(), dueChanged = true)
            assignment
        }
        notifyTargets(view, assignment, Change.CREATED)
        return AssignmentView(assignment, null, null, null)
    }

    /**
     * 과제를 고친다(통째로 바꾸기). 마감이 바뀌면 대상 참가자에게 알리고 마감 알림을 다시 보낸다. 낸 것은 그대로 둔다(늦게 냄 표시도).
     * @throws NotFoundException 없는 과제일 때(ASSIGNMENT_NOT_FOUND)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, InvalidInputException::class)
    fun update(user: User, assignmentId: AssignmentId, draft: AssignmentDraft): AssignmentView {
        val current = assignmentRepository.find(assignmentId) ?: throw assignmentNotFound(assignmentId)
        authorityService.require(user, Permission.ASSIGNMENT_MANAGE, Scope.activity(current.activityId))
        val view = viewOf(current.activityId)
        val (assignment, dueChanged) = inTransaction {
            val activity = activityService.lockForJoining(current.activityId)
            val before = assignmentRepository.find(assignmentId) ?: throw assignmentNotFound(assignmentId)
            val assignment = draft.build(assignmentId, activity)
            val dueChanged = assignment.dueAt != before.dueAt
            assignmentRepository.save(assignment, now(), dueChanged)
            assignment to dueChanged
        }
        if (dueChanged) notifyTargets(view, assignment, Change.DUE_CHANGED)
        return AssignmentView(assignment, null, null, null)
    }

    // 과제를 지운다(낸 것도 함께). 운영자이거나 assignment.manage. 없는 과제면 404
    @Throws(NotFoundException::class, ForbiddenException::class)
    fun delete(user: User, assignmentId: AssignmentId) {
        val current = assignmentRepository.find(assignmentId) ?: throw assignmentNotFound(assignmentId)
        authorityService.require(user, Permission.ASSIGNMENT_MANAGE, Scope.activity(current.activityId))
        inTransaction {
            activityService.lockForJoining(current.activityId)
            assignmentRepository.delete(assignmentId)
        }
    }

    /**
     * 과제 하나의 제출 현황: 대상인 확정된 참가자마다 상태와 낸 것(D-53: 호스트만 본다). 운영자이거나 submission.evaluate · assignment.manage.
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    fun submissions(user: User, assignmentId: AssignmentId): SubmissionList {
        val assignment = assignmentRepository.find(assignmentId) ?: throw assignmentNotFound(assignmentId)
        val scope = Scope.activity(assignment.activityId)
        if (!authorityService.allows(user, Permission.ASSIGNMENT_MANAGE, scope)) {
            authorityService.require(user, Permission.SUBMISSION_EVALUATE, scope)
        }
        val activity = viewOf(assignment.activityId).activity
        val submissions = assignmentRepository.findSubmissions(listOf(assignmentId), null).associateBy { it.userId }
        val now = seoulNow()
        val rows = targetsOf(activity, assignment, participationService.confirmed(assignment.activityId)).map {
            val submission = submissions[it.applicant.applicant.userId]
            SubmissionRow(it, assignment.statusOf(submission, now), submission)
        }
        return SubmissionList(assignment, rows)
    }

    /**
     * 내 제출(마감 전에는 몇 번이든 다시 내고 마지막 것이 남는다). 그 과제의 대상인 확정된 참가자만 낸다.
     * @throws NotFoundException 없는 과제(ASSIGNMENT_NOT_FOUND), 대상이 아닌 과제도 같다
     * @throws ConflictException 확정된 참가자가 아닐 때(NOT_PARTICIPANT), 낼 수 있기 전(ASSIGNMENT_NOT_OPEN), 마감이 지남(ASSIGNMENT_CLOSED)
     * @throws InvalidInputException 링크 · 메모 규칙
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    fun submit(user: User, assignmentId: AssignmentId, links: List<String>, memo: String?): AssignmentView {
        val (assignment, activity) = mine(user, assignmentId)
        val now = seoulNow()
        val submission = assignment.submit(user.id, links, memo, now(), now)
        inTransaction {
            activityService.lockForRecord(activity.id)
            if (assignmentRepository.find(assignmentId) == null) throw assignmentNotFound(assignmentId)
            assignmentRepository.saveSubmission(submission, activity.id)
        }
        return AssignmentView(assignment, assignment.statusOf(submission, now), submission, null)
    }

    // 낸 것을 거둔다(낼 수 있는 동안만, 마감 뒤에 늦은 제출을 받지 않으면 409 ASSIGNMENT_CLOSED). 내지 않았어도 그대로 끝난다
    @Throws(NotFoundException::class, ConflictException::class)
    fun cancel(user: User, assignmentId: AssignmentId): AssignmentView {
        val (assignment, _) = mine(user, assignmentId)
        val now = seoulNow()
        assignment.requireCancellable(now)
        assignmentRepository.deleteSubmission(assignmentId, user.id)
        return AssignmentView(assignment, assignment.statusOf(null, now), null, null)
    }

    // 캘린더 구독 주소(docs/api/calendar-feed.md "과제 마감"): 확정된 참가자인 앱 참여 활동마다 내가 대상인 과제
    fun deadlines(views: List<ParticipationView>): Map<ActivityId, List<Assignment>> {
        val confirmed = views.filter {
            it.participation.application?.status == ApprovalStatus.APPROVED && it.state.participant
        }
        if (confirmed.isEmpty()) return emptyMap()
        val byActivity = assignmentRepository.findAll(
            confirmed.map {
                it.participation.activityId
            },
        ).groupBy { it.activityId }
        return confirmed.associate { view ->
            val mine = view.state.resolved.tracks.map { it.id }
            view.participation.activityId to byActivity[view.participation.activityId].orEmpty().filter {
                it.appliesTo(view.activity.activity, mine)
            }
        }
    }

    // 1분마다(adaptor/scheduling/AssignmentReminderScheduler): 마감 24시간 안에 든 과제(낼 수 있게 된 것)를 아직 내지 않은 대상 참가자에게
    // 한 번 알린다(계약 "마감 24시간 전에 아직 내지 않은 참가자에게 한 번"). 보낸 것으로 먼저 표시하고(한 번만) 보낸다. 트랜잭션 밖에서 돈다
    fun sendDueReminders() {
        val now = seoulNow()
        val due = assignmentRepository.findUnreminded(now.toLocalDate(), now.toLocalDate().plusDays(1))
            .filter {
                it.due >= now && it.due <= now.plusHours(REMINDER_HOURS) &&
                    (it.opens == null || it.opens!! <= now)
            }
        if (due.isEmpty()) return
        var sent = 0
        due.forEach { assignment ->
            if (!assignmentRepository.claimReminder(assignment.id, now())) return@forEach
            val view = activityService.find(listOf(assignment.activityId), now)[assignment.activityId] ?: return@forEach
            val submitted = assignmentRepository.findSubmissions(listOf(assignment.id), null).map { it.userId }.toSet()
            targetsOf(view.activity, assignment, participationService.confirmed(assignment.activityId))
                .filter { it.applicant.applicant.userId !in submitted }
                .forEach {
                    notificationService.notify(it.applicant.applicant.userId, draft(view, assignment, Change.DUE_SOON))
                    sent++
                }
        }
        log.info("Assignment reminders: assignments {}, sent {}", due.size, sent)
    }

    private fun notifyTargets(view: ActivityView, assignment: Assignment, change: Change) {
        targetsOf(view.activity, assignment, participationService.confirmed(assignment.activityId)).forEach {
            notificationService.notify(it.applicant.applicant.userId, draft(view, assignment, change))
        }
    }

    private fun draft(view: ActivityView, assignment: Assignment, change: Change): NotificationDraft {
        val name = view.activity.name
        val (type, body) = when (change) {
            Change.CREATED -> NotificationType.ASSIGNMENT_POSTED to "새 과제가 있어요: ${assignment.title}"
            Change.DUE_CHANGED -> NotificationType.ASSIGNMENT_POSTED to "${assignment.title} 마감이 바뀌었어요"
            Change.DUE_SOON -> NotificationType.ASSIGNMENT_DUE to "${assignment.title} 마감까지 하루 남았어요"
        }
        return NotificationDraft(
            type = type,
            subject = name,
            message = "$name $body",
            pushTitle = name,
            pushBody = body,
            activityId = view.activity.id,
            iconUrl = view.program.host?.logoUrl,
            thumbnailUrl = view.program.program.cover?.url,
            data = buildMap {
                put("assignmentId", assignment.id.toString())
                if (type == NotificationType.ASSIGNMENT_POSTED) put("change", change.name)
            },
        )
    }

    private fun AssignmentDraft.build(id: AssignmentId, activity: Activity) = Assignment.create(
        id = id,
        activity = activity,
        chapters = assignmentRepository.findChapters(activity.id).map { it.id },
        chapterId = chapterId,
        title = title,
        description = description,
        howToSubmit = howToSubmit,
        opensAt = opensAt,
        dueAt = dueAt,
        acceptLate = acceptLate,
        trackIds = trackIds,
    )

    private fun targetsOf(activity: Activity, assignment: Assignment, confirmed: List<ConfirmedParticipant>) =
        confirmed.filter { assignment.appliesTo(activity, it.trackIds) }

    // 내가 대상인 과제와 그 활동. 확정된 참가자가 아니면 409, 대상이 아니면 없는 과제와 같다
    private fun mine(user: User, assignmentId: AssignmentId): Pair<Assignment, Activity> {
        val assignment = assignmentRepository.find(assignmentId) ?: throw assignmentNotFound(assignmentId)
        val activity = viewOf(assignment.activityId).activity
        if (!assignment.appliesTo(activity, myTracks(user.id, activity.id))) throw assignmentNotFound(assignmentId)
        return assignment to activity
    }

    // 확정된 참가자의 해석된 구분 항목. 확정된 참가자가 아니면 409 NOT_PARTICIPANT
    private fun myTracks(userId: UserId, activityId: ActivityId): List<TrackId> =
        participationService.find(userId, activityId)
            ?.takeIf { it.participation.application?.status == ApprovalStatus.APPROVED }
            ?.state?.resolved?.tracks?.map { it.id }
            ?: throw ConflictException("참가가 확정된 활동이 아닙니다", "Not a participant: $activityId", "NOT_PARTICIPANT")

    private fun isHost(user: User, activityId: ActivityId): Boolean {
        val scope = Scope.activity(activityId)
        return listOf(Permission.ASSIGNMENT_MANAGE, Permission.SUBMISSION_EVALUATE, Permission.ACTIVITY_EDIT)
            .any { authorityService.allows(user, it, scope) }
    }

    // 챕터의 기간: 속한 일정(날짜가 있는 것)의 시작 · 끝과 속한 과제의 마감 가운데 가장 이른 것과 가장 늦은 것
    // shows는 실을 과제(가리기, 기본은 모두)
    private fun chapterViews(
        activity: Activity,
        chapters: List<Chapter>,
        shows: (Assignment) -> Boolean = { true },
    ): List<ChapterView> {
        val schedules = activity.allSchedules().associateBy { it.id }
        val assignments = assignmentRepository.findAll(listOf(activity.id)).filter(shows).groupBy { it.chapterId }
        return chapters.map { chapter ->
            val moments = chapter.scheduleIds.mapNotNull { schedules[it] }.flatMap { listOfNotNull(it.from, it.to) } +
                assignments[chapter.id].orEmpty().flatMap { listOfNotNull(it.opensAt, it.dueAt) }
            val sorted = moments.sortedWith(compareBy({ it.date }, { it.time }))
            ChapterView(
                chapter,
                assignments[chapter.id].orEmpty().map {
                    it.id
                },
                MomentRange(sorted.firstOrNull(), sorted.lastOrNull()),
            )
        }
    }

    private fun requireProgram(view: ActivityView) {
        if (view.program.program.kind.mode == ProgramMode.EVENT) {
            throw ConflictException("이벤트에는 챕터와 과제가 없습니다", "Event: ${view.activity.id}", "NOT_PROGRAM")
        }
    }

    private fun requireAppJoin(activity: Activity) {
        if (activity.joining.mode == JoinMode.EXTERNAL) {
            throw ConflictException("수집한 활동에는 과제를 두지 않습니다", "External: ${activity.id}", "NOT_APP_JOIN")
        }
    }

    private fun viewOf(activityId: ActivityId): ActivityView =
        activityService.find(listOf(activityId), seoulNow())[activityId]
            ?: throw NotFoundException("활동을 찾을 수 없습니다", "Activity not found: $activityId")

    @Suppress("UNCHECKED_CAST")
    private fun <T> inTransaction(block: () -> T): T = transactionTemplate.execute { block() } as T

    private fun assignmentNotFound(id: AssignmentId) =
        NotFoundException("과제를 찾을 수 없습니다", "Assignment not found: $id", "ASSIGNMENT_NOT_FOUND")

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private fun seoulNow() = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)

    private enum class Change { CREATED, DUE_CHANGED, DUE_SOON }

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        const val REMINDER_HOURS = 24L
    }
}

data class ChapterDraft(val id: ChapterId?, val name: String, val scheduleIds: List<ScheduleId>)

// 요청의 과제(만들기 · 고치기)
data class AssignmentDraft(
    val chapterId: ChapterId?,
    val title: String,
    val description: String?,
    val howToSubmit: String?,
    val opensAt: Moment?,
    val dueAt: Moment,
    val acceptLate: Boolean,
    val trackIds: List<TrackId>,
)

// 챕터 하나와 속한 과제 id(마감 순), 기간
data class ChapterView(val chapter: Chapter, val assignmentIds: List<AssignmentId>, val period: MomentRange)

// 과제 하나. 참가자에게는 status · submission(내 것), 호스트에게는 counts가 있다
data class AssignmentView(
    val assignment: Assignment,
    val status: SubmissionStatus?,
    val submission: Submission?,
    val counts: SubmissionCounts?,
)

data class AssignmentList(val host: Boolean, val items: List<AssignmentView>)

// 대상인 확정된 참가자 수와 낸 수(마감 전에 냄 · 늦게 냄)
data class SubmissionCounts(val targets: Int, val submitted: Int, val late: Int)

data class SubmissionRow(
    val participant: ConfirmedParticipant,
    val status: SubmissionStatus,
    val submission: Submission?,
)

data class SubmissionList(val assignment: Assignment, val rows: List<SubmissionRow>)
