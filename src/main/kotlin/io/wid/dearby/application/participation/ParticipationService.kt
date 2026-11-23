package io.wid.dearby.application.participation

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.applicationform.ApplicationFormService
import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.participation.required.ParticipationRepository
import io.wid.dearby.application.pastactivity.required.PastActivityRepository
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.JoinMode
import io.wid.dearby.domain.activity.LinkViewer
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.StatusOptionId
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.activity.hidingGroups
import io.wid.dearby.domain.activity.hidingOtherTracks
import io.wid.dearby.domain.activity.stageNames
import io.wid.dearby.domain.applicationform.AnswerDraft
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.participation.ApprovalStatus
import io.wid.dearby.domain.participation.Participation
import io.wid.dearby.domain.participation.ParticipationState
import io.wid.dearby.domain.participation.ParticipationStatus
import io.wid.dearby.domain.participation.SaveType
import io.wid.dearby.domain.participation.attend
import io.wid.dearby.domain.participation.complete
import io.wid.dearby.domain.participation.completeSelf
import io.wid.dearby.domain.participation.decideConfirmation
import io.wid.dearby.domain.participation.position
import io.wid.dearby.domain.participation.unattend
import io.wid.dearby.domain.pastactivity.PersonalRecordState
import io.wid.dearby.domain.program.ProgramMode
import io.wid.dearby.domain.user.User
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

// 참가 기록과 단계 상태(docs/api/participation.md, #104): 담기(지원함·찜·캘린더에만)와 고른 구분, 선발 단계마다 사용자가 스스로 남기는 결과,
// 그것으로 계산한 상태의 조회(홈의 내 활동 묶음, 참여 이력, 프로필의 활동 섹션). 모두 토큰의 사용자 자신의 기록만 다룬다.
// activity를 한 방향으로 부르고 activity는 이 도메인을 모른다. 바꾸는 규칙은 Participation에, 상태 계산은 ParticipationState에 있고
// 여기서는 잠금·불러오기, 메서드 부르기, 저장과 트랜잭션만 한다(#35).
// 쓰기는 먼저 활동 행을 잠그고(ActivityService.lockForRecord) 읽은 활동으로 검증한다: 관리자의 고치기·지우기와 차례가 정해진다.
// 조회는 참가 기록과 활동·프로그램을 차례로 읽으므로 한 시점의 DB를 보게 한다(REPEATABLE_READ)
@Service
// 공개 함수 하나가 참가 기록의 쓰임새 하나다(담기 · 신청 · 단계 기록 · 조회 · 명함에 보일 활동 · 파기, 팀 지원).
// 팀 지원(team이 부름)도 신청과 같은 잠금 · 정원 셈을 써야 해 이 클래스에 둔다
@Suppress("TooManyFunctions", "LargeClass")
class ParticipationService(
    private val participationRepository: ParticipationRepository,
    private val activityService: ActivityService,
    private val authorityService: AuthorityService,
    private val uploadService: UploadService,
    private val applicationFormService: ApplicationFormService,
    private val pastActivityRepository: PastActivityRepository,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 내 활동 목록(지원함·찜. 캘린더에만 넣은 활동은 내 활동이 아니라 뺀다)의 한 쪽과 조건에 맞는 전체 수.
     * statuses가 비어 있지 않으면 그 상태만, from·to(둘 다 포함)가 있으면 참여 이력의 날짜(ParticipationState.date)가 그 안인 것만.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때, to가 from보다 앞설 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(
        userId: UserId,
        statuses: Collection<ParticipationStatus>,
        dates: ClosedRange<LocalDate>?,
        sort: ParticipationSort,
        page: Int,
        size: Int,
    ): ParticipationPage {
        if (page < 0) throw InvalidInputException("요청 값이 올바르지 않습니다: page")
        if (size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        // 개인 기록(목록에 없는 지난 활동, 지난 활동 추가)도 같은 규칙으로 섞는다
        val views = (views(userId) + personalRecords(userId))
            .filter { it.recordStatus != null && (statuses.isEmpty() || it.recordStatus in statuses) }
            .filter { dates == null || it.recordDate in dates }
            .sortedWith(if (sort == ParticipationSort.STATUS) BY_STATUS else BY_DATE)
        val offset = page.toLong() * size
        return ParticipationPage(
            if (offset <
                views.size
            ) {
                views.drop(offset.toInt()).take(size)
            } else {
                emptyList()
            },
            views.size,
        )
    }

    /**
     * 그 활동에 대한 내 기록 하나(캘린더에만 넣은 것도 준다. 활동 상세가 행동 줄을 그린다).
     * @throws NotFoundException 담지 않은 활동일 때(MY_ACTIVITY_NOT_FOUND). 없는 활동도 같다
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(userId: UserId, activityId: ActivityId): ParticipationView = view(userId, activityId)

    /**
     * 활동의 타임라인(docs/api/participation.md "활동의 타임라인"): 선발 과정 카드와 일정 카드의 재료를 고른 구분 조합으로 계산한다.
     * trackIds가 null이면 내 참가 기록이 고른 구분을 쓴다(기록이 없으면 아무것도 고르지 않은 것). 이 활동에 없는 id는 고르지 않은 것으로 본다.
     * 일정이 갈리는 구분(Activity.choiceGroups)을 다 고르지 않았으면 날짜를 주지 않고 단계 이름만 준다. 내 진행 상태는 지원함으로 담았고 고른 조합이
     * (일정이 갈리는 구분에서) 내 구분과 같을 때만 붙는다.
     * @throws NotFoundException 없는 활동이거나 그 프로그램이 viewer에게 열리지 않을 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun timeline(activityId: ActivityId, trackIds: Collection<TrackId>?, viewer: User?): ActivityTimeline {
        val view = activityService.get(activityId, viewer)
        // 다른 트랙의 일정 가리기: 확정된 참가자는 가린 구분에서 다른 트랙을 골라 볼 수 없다(내 트랙으로 계산한다)
        val hiding = hidingFor(viewer, view.activity)
        val activity = hiding?.let { view.activity.hidingOtherTracks(it) } ?: view.activity
        val state = viewer?.let { participationRepository.find(it.id, activityId) }
            ?.let { it to ParticipationState.of(activity, it, seoulNow()) }
        val mine = state?.second?.resolved?.tracks
        val choiceGroups = activity.choiceGroups()
        val hidden = activity.hidingGroups().flatMap { group -> group.tracks.map { it.id } }.toSet()
        val asked = (trackIds ?: mine.orEmpty().map { it.id })
            .let { ids -> if (hiding == null) ids else ids.filter { it !in hidden } + hiding.filter { it in hidden } }
        val requested = activity.resolve(asked)
        // 내 구분으로 본 것인지는 일정이 갈리는 구분의 항목만 견준다(화면은 그 구분만 묻는다). 같으면 내 구분 전부로 계산한다
        val deciding = choiceGroups.flatMap { it.tracks }.toSet()
        val isMine = mine != null && mine.filter { it in deciding } == requested.tracks.filter { it in deciding }
        val resolved = state?.second?.resolved?.takeIf { isMine } ?: requested
        val datesHidden = choiceGroups.any { group -> group.tracks.none { it in resolved.tracks } }
        return ActivityTimeline(
            activity = view,
            choiceGroups = choiceGroups,
            chosen = resolved.tracks,
            mine = mine,
            isMine = isMine,
            datesHidden = datesHidden,
            stages = if (datesHidden) activity.stageNames(resolved) else resolved.stages,
            resolved = resolved,
            progress = state?.takeIf { isMine && it.first.saveType == SaveType.APPLIED }?.second?.selection,
        )
    }

    /**
     * 다른 트랙의 일정 가리기(docs/api/activity.md "트랙 설정", 계약 "켜면 확정된 참가자에게는 공통인 것과 자기 트랙의 것만 보입니다"):
     * viewer가 그 활동의 확정된 참가자(ParticipationState.participant)이고 호스트(운영자, activity.edit · participant.view)가 아니며
     * 가리기를 켠 구분이 있으면 그 사람이 속한 항목(묶음 순서). 아니면 null(가리지 않는다). 방문자와 지원자에게는 가리지 않는다(D-54)
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun hidingFor(viewer: User?, activity: Activity): List<TrackId>? {
        if (viewer == null || activity.hidingGroups().isEmpty()) return null
        val participation = participationRepository.find(viewer.id, activity.id) ?: return null
        val state = ParticipationState.of(activity, participation, seoulNow()).takeIf { it.participant } ?: return null
        val scope = Scope.activity(activity.id)
        if (listOf(Permission.ACTIVITY_EDIT, Permission.PARTICIPANT_VIEW).any {
                authorityService.allows(viewer, it, scope)
            }
        ) {
            return null
        }
        return state.resolved.tracks.map { it.id }
    }

    /**
     * 그 활동의 접속 링크를 viewer가 어디까지 보는지(계약 "장소와 온라인", docs/api/activity.md "접속 링크 공개"): 고칠 수 있는 사람
     * (activity.edit, 운영자)과 "모두에게 공개"인 활동의 누구나는 모두, 확정된 참가자는 자기 구분 항목이 대상인 것만, 선발이 남은 지원자는
     * 자기 구분 항목이 대상인 선발 일정만, 그 밖에는 보지 못한다
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun linkViewer(viewer: User?, activity: Activity): LinkViewer {
        if (viewer == null || activity.onlineLinksPublic) return LinkViewer.of(activity, false, null)
        val scope = Scope.activity(activity.id)
        if (authorityService.allows(viewer, Permission.ACTIVITY_EDIT, scope)) return LinkViewer.EDITOR
        val participation = participationRepository.find(viewer.id, activity.id)
            ?: return LinkViewer.of(activity, false, null)
        return ParticipationState.of(activity, participation, seoulNow()).linkViewer(activity)
    }

    // 그 활동에 대한 그 사용자의 기록과 지금 시각으로 계산한 상태. 담지 않았으면 null(시간표가 내 구분과 확정 여부를 읽는다)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun find(userId: UserId, activityId: ActivityId): ParticipationView? =
        participationRepository.find(userId, activityId)?.let { views(listOf(it)).single() }

    // 그 사용자의 참가 기록 전부(지원함 · 찜 · 캘린더에만)와 지금 시각으로 계산한 상태. 캘린더 구독 주소(docs/api/calendar-feed.md)가 쓴다.
    // 순서는 정하지 않는다
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun all(userId: UserId): List<ParticipationView> = views(userId)

    // 프로필의 활동 섹션(시안 ㉗-a). 주인만 본다(명함에 담아 건넨 사람에게 보이기는 sharedProfileActivities가 이 규칙을 가져다 쓴다).
    // 두 섹션 모두 참가자(ParticipationState.participant)인 활동만이다. 참여 중: 대기 중이거나 참여 중, 다음 일정이 가까운 순.
    // 지난 활동: 활동 기간이 끝난 것, 끝난 날이 최근인 순. 탈락으로 남긴 활동, 선발 단계가 남은 채 기간이 끝난 활동, 찜은 넣지 않는다
    // (참여했다고 남긴 적이 없다)
    // 지난 활동 추가: 개인 기록(목록에 없는 지난 활동)도 섞고, 주인에게는 호스트의 확인을 기다리는 참여 확인 요청도 보인다("확인 기다리는 중")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun profileActivities(userId: UserId): ProfileActivities = sections(userId, owner = true)

    private fun sections(userId: UserId, owner: Boolean): ProfileActivities {
        val now = seoulNow()
        val (past, participating) = (
            views(userId).filter { it.state.participant || (owner && it.pendingConfirmation) } +
                personalRecords(userId)
            )
            // 확인을 기다리는 참여 확인 요청은 활동 기간으로 가른다(끝났으면 지난 활동)
            .partition {
                it.recordStatus == ParticipationStatus.ENDED ||
                    (it is ParticipationView && it.pendingOver(now))
            }
        return ProfileActivities(participating.sortedWith(BY_NEXT), past.sortedWith(BY_END_DESC))
    }

    // 그 사용자의 개인 기록(활동에 이어지지 않은 지난 활동 등록 요청)과 지금 상태
    private fun personalRecords(userId: UserId): List<PersonalRecordView> {
        val now = seoulNow()
        return pastActivityRepository.findByUser(userId).filter { it.first.personal }.map { (request, organization) ->
            PersonalRecordView(request, organization, PersonalRecordState.of(request, now))
        }
    }

    // 그 사용자의 프로필 활동 섹션 가운데 viewer에게 열리는 활동만(명함에 활동 기록을 담아 건넸을 때 받은 사람이 본다,
    // docs/api/card-exchange.md). 숨긴 프로그램 · 연 사람이 탈퇴한 프로그램의 활동은 빠진다(ActivityService.findOpenTo와 같은 판정).
    // 누구에게 보일지(건넨 명함에 그 묶음이 담겼는지)는 부르는 쪽(card)이 정한다
    // 개인 기록은 열림 판정 없이 함께 보인다(본인과 명함을 받은 사람에게만, 계약 05 "지난 활동 추가")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun sharedProfileActivities(userId: UserId, viewer: User?): ProfileActivities {
        val activities = sections(userId, owner = false)
        val open = activityService.findOpenTo(
            (activities.participating + activities.past).filterIsInstance<ParticipationView>().map {
                it.activity.activity.id
            },
            viewer,
        )
        val shown = { record: ActivityRecordView ->
            record !is ParticipationView || record.activity.activity.id in open
        }
        return ProfileActivities(activities.participating.filter(shown), activities.past.filter(shown))
    }

    // 그 사용자가 그 활동의 참가자인지(ParticipationState.participant: 프로필 활동 섹션에 나오는 활동). 담지 않았으면 false.
    // 받은 명함에 만난 활동을 붙일 때 쓴다(docs/api/card-exchange.md "받은 명함")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun isParticipant(userId: UserId, activityId: ActivityId): Boolean =
        participationRepository.find(userId, activityId)?.let { views(listOf(it)).single().state.participant } ?: false

    /**
     * 활동을 담거나(지원함·찜·캘린더에만) 담은 방식·고른 구분을 통째로 바꾼다. 단계 기록은 그대로 둔다.
     * @throws NotFoundException 없는 활동일 때
     * @throws InvalidInputException 그 활동의 항목이 아닌 trackIds, 한 묶음에서 둘 이상 골랐을 때
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(NotFoundException::class, InvalidInputException::class, AuthenticationFailedException::class)
    @Transactional
    fun save(
        userId: UserId,
        activityId: ActivityId,
        saveType: SaveType,
        trackIds: Collection<TrackId>,
    ): ParticipationView {
        // 앱 참여 활동은 신청 · 결정과 같은 잠금으로 잡는다(정원 · 신청 칸을 덮어쓰지 않게). 그 밖에는 사용자끼리 막지 않는 key share다
        val appJoin = activityService.joinModeOf(activityId).let { it != null && it != JoinMode.EXTERNAL }
        val activity = if (appJoin) {
            activityService.lockForJoining(
                activityId,
            )
        } else {
            activityService.lockForRecord(activityId)
        }
        if ((activity.joining.mode != JoinMode.EXTERNAL) != appJoin) {
            throw ConflictException("활동이 방금 바뀌었습니다. 다시 시도해 주세요", "Join mode changed: $activityId", "ACTIVITY_CHANGED")
        }
        val at = now()
        val current = participationRepository.findForUpdate(userId, activityId)
        requireSaveFitsJoinMode(activity, current, saveType)
        val saved = current?.save(
            activity,
            saveType,
            trackIds,
            approvedByTrack(activity, userId),
            tracksLocked = appJoin && activity.recruitmentStatus(seoulNow()) == RecruitmentStatus.CLOSED,
        ) ?: Participation.create(userId, activity, saveType, trackIds, at)
        participationRepository.save(saved, at)
        return view(userId, activityId)
    }

    /**
     * 앱 참여 활동(INSTANT · APPROVAL)에 참여를 신청한다(#117, docs/api/participation.md "앱 참여 신청"). 바로 참여는 정원 안이면 바로 승인,
     * 개설자 승인은 대기다. 모집 중(recruitmentStatus OPEN)일 때만 받는다. 이미 대기 · 승인이면 고른 구분만 바꾼다.
     * @throws NotFoundException 없는 활동이거나 그 프로그램이 열리지 않을 때(숨김 · 연 사람 탈퇴)
     * @throws ConflictException 앱 참여 활동이 아닐 때(NOT_APP_JOIN), 모집 중이 아닐 때(RECRUITMENT_NOT_OPEN), 정원이 찼을 때(FULL),
     *   바로 참여에서 거절된 뒤(APPLICATION_REJECTED)
     * @throws InvalidInputException 그 활동의 항목이 아닌 trackIds
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(
        NotFoundException::class,
        ConflictException::class,
        InvalidInputException::class,
        AuthenticationFailedException::class,
    )
    @Transactional
    fun apply(
        user: User,
        activityId: ActivityId,
        trackIds: Collection<TrackId>,
        answerDrafts: List<AnswerDraft>? = null,
    ): ParticipationView {
        val activity = activityService.lockForApplication(activityId, user)
        val current = participationRepository.findForUpdate(user.id, activityId)
        val reapplying = current?.application?.status.let { it == null || it == ApprovalStatus.REJECTED }
        val appJoin = activity.joining.mode != JoinMode.EXTERNAL
        val closed = appJoin && activity.recruitmentStatus(seoulNow()) != RecruitmentStatus.OPEN
        // 답을 바꾸는 것도 새 신청처럼 모집 중에만 받는다(마감 뒤에 답을 고치지 않게)
        if (closed && (reapplying || answerDrafts != null)) {
            throw ConflictException("모집 중이 아닙니다", "Recruitment not open: $activityId", "RECRUITMENT_NOT_OPEN")
        }
        if (answerDrafts != null && current?.application?.status == ApprovalStatus.APPROVED) {
            throw ConflictException(
                "확정된 신청의 답은 바꿀 수 없습니다",
                "Answers of approved application: $activityId ${user.id}",
                "APPLICATION_DECIDED",
            )
        }
        // 지원서 질문(docs/api/participation.md "지원서 질문과 답변"): 보낸 답은 질문으로 검사해 통째로 바꾸고, 보내지 않으면 저장된 답을 둔다.
        // 새 신청(처음이거나 거절된 뒤)은 필수 질문에 모두 답해야 한다
        val form = applicationFormService.form(activityId)
        val answers = answerDrafts?.takeIf { appJoin }?.let { form.answer(it) }
        if (reapplying && appJoin) form.requireAnswered(answers ?: applicationFormService.answers(activityId, user.id))
        val at = now()
        val applied = Participation.apply(
            current,
            user.id,
            activity,
            trackIds,
            at,
            participationRepository.countApproved(activityId, user.id),
            approvedByTrack(activity, user.id),
            tracksLocked = closed,
        )
        participationRepository.save(applied, at)
        answers?.let { applicationFormService.saveAnswers(activityId, user.id, it) }
        return view(user.id, activityId)
    }

    /**
     * 팀으로 지원한다(docs/api/team.md "팀으로 지원하기", 계약 "지원하면 팀원마다 신청이 하나씩 생기고, 모두 같은 팀에 묶입니다"). 팀장이 고른 구분이
     * 팀원 모두에게(D-45), 지원서 답은 팀장 것 하나(D-39)다. 모집 중일 때만, 팀원 가운데 대기 · 확정인 신청이 있으면 받지 않는다. 바로 참여는
     * 팀원 모두를 정원(사람 수, D-38) 안에서 승인한다. 이미 지원한 팀이면(모두 같은 팀의 신청) 구분과 답만 바꾼다. 부르는 쪽(team)이 트랜잭션을 연다.
     * @throws ConflictException NOT_APP_JOIN, RECRUITMENT_NOT_OPEN, MEMBER_ALREADY_APPLIED, FULL, TRACK_FULL, APPLICATION_DECIDED
     * @throws InvalidInputException 그 활동의 항목이 아닌 trackIds, 답 규칙
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    @Transactional
    fun applyAsTeam(
        leader: User,
        activityId: ActivityId,
        teamId: java.util.UUID,
        memberIds: List<UserId>,
        trackIds: Collection<TrackId>,
        answerDrafts: List<AnswerDraft>?,
    ): List<Participation> {
        val activity = activityService.lockForApplication(activityId, leader)
        val currents = memberIds.associateWith { participationRepository.findForUpdate(it, activityId) }
        val reapplying = requireTeamApplicable(activity, currents, teamId, answerDrafts != null)
        val form = applicationFormService.form(activityId)
        val answers = answerDrafts?.let { form.answer(it) }
        if (reapplying) form.requireAnswered(answers ?: applicationFormService.answers(activityId, leader.id))
        val at = now()
        // 정원 셈: 이 팀원들을 뺀 확정된 수에서 시작해 확정되는 팀원을 한 사람씩 더한다(사람 수, D-38)
        val others = participationRepository.findApplications(activityId, forUpdate = false)
            .filter { it.application?.status == ApprovalStatus.APPROVED && it.userId !in memberIds }
        var approved = others.size
        val byTrack = others.flatMap { it.trackIds }.groupingBy { it }.eachCount().toMutableMap()
        val saved = memberIds.map { memberId ->
            val applied = Participation.apply(
                currents[memberId],
                memberId,
                activity,
                trackIds,
                at,
                approved,
                byTrack,
                teamId,
            )
            if (applied.application?.status == ApprovalStatus.APPROVED) {
                approved++
                applied.trackIds.forEach { byTrack[it] = (byTrack[it] ?: 0) + 1 }
            }
            participationRepository.save(applied, at)
            applied
        }
        answers?.let { applicationFormService.saveAnswers(activityId, leader.id, it) }
        return saved
    }

    // 팀 지원을 받을 수 있는지 보고 새 지원인지(아니면 이미 이 팀으로 낸 신청을 고치는 것)를 돌려준다
    private fun requireTeamApplicable(
        activity: Activity,
        currents: Map<UserId, Participation?>,
        teamId: java.util.UUID,
        changesAnswers: Boolean,
    ): Boolean {
        if (activity.joining.mode == JoinMode.EXTERNAL) {
            throw ConflictException("앱에서 참여하는 활동이 아닙니다", "Not app join: ${activity.id}", "NOT_APP_JOIN")
        }
        if (activity.recruitmentStatus(seoulNow()) != RecruitmentStatus.OPEN) {
            throw ConflictException("모집 중이 아닙니다", "Recruitment not open: ${activity.id}", "RECRUITMENT_NOT_OPEN")
        }
        // 확인을 기다리는 참여 확인 요청(지난 활동 추가)은 지원이 아니다
        val live = currents.values.filterNotNull().filter {
            it.application?.pendingConfirmation != true &&
                (it.application?.status == ApprovalStatus.PENDING || it.application?.status == ApprovalStatus.APPROVED)
        }
        if (live.isNotEmpty() && (live.size != currents.size || live.any { it.teamId != teamId })) {
            throw ConflictException(
                "이미 이 활동에 지원한 팀원이 있습니다",
                "Member already applied: ${activity.id}",
                "MEMBER_ALREADY_APPLIED",
            )
        }
        if (changesAnswers && live.any { it.application?.status == ApprovalStatus.APPROVED }) {
            throw ConflictException(
                "확정된 신청의 답은 바꿀 수 없습니다",
                "Answers of approved team: ${activity.id} $teamId",
                "APPLICATION_DECIDED",
            )
        }
        return live.isEmpty()
    }

    /**
     * 지원한 팀에 새로 든 팀원의 신청을 만든다(같은 팀 팀원 template의 신청을 따른다). 부르는 쪽(team)이 트랜잭션을 연다.
     * @throws ConflictException 모집 중이 아님(RECRUITMENT_NOT_OPEN), 정원(FULL, TRACK_FULL)
     */
    @Throws(ConflictException::class)
    @Transactional
    fun joinTeamApplication(userId: UserId, activityId: ActivityId, template: Participation): Participation {
        val activity = activityService.lockForJoining(activityId)
        if (activity.recruitmentStatus(seoulNow()) != RecruitmentStatus.OPEN) {
            throw ConflictException("모집 중이 아닙니다", "Recruitment not open: $activityId", "RECRUITMENT_NOT_OPEN")
        }
        val joined = Participation.joinTeam(
            participationRepository.findForUpdate(userId, activityId),
            userId,
            activity,
            template,
            now(),
            participationRepository.countApproved(activityId, userId),
            approvedByTrack(activity, userId),
        )
        participationRepository.save(joined, now())
        return joined
    }

    // 그 활동의 신청자(탈퇴한 사람은 빼고, 신청 순). 인가는 부르는 쪽(팀 찾기)이 한다
    @Transactional(readOnly = true)
    fun applicantsOf(activityId: ActivityId): List<Applicant> = participationRepository.findApplicants(activityId)

    // 그 활동의 그 팀으로 낸 신청들(탈퇴한 사람은 빼고, 신청 순)
    @Transactional(readOnly = true)
    fun teamApplications(activityId: ActivityId, teamId: java.util.UUID): List<Participation> =
        participationRepository.findApplications(activityId, forUpdate = false).filter { it.teamId == teamId }

    /**
     * 내 신청과 내가 낸 답(docs/api/participation.md "지원서 질문과 답변"). 답은 본인과 호스트만 본다.
     * @throws NotFoundException 그 활동에 내 앱 참여 신청이 없을 때(APPLICATION_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun myApplication(userId: UserId, activityId: ActivityId): ApplicationDetail {
        val participation = participationRepository.find(userId, activityId)?.takeIf { it.application != null }
            ?: throw applicationNotFound(activityId, userId)
        return ApplicationDetail(
            participation,
            applicationFormService.form(activityId),
            applicationFormService.answers(activityId, userId),
        )
    }

    /**
     * 신청자 한 사람(기본 프로필과 신청, 고른 구분, 지원서 답). 운영자이거나 그 활동에서 participant.view나 participant.decide가 있어야 한다.
     * @throws NotFoundException 없는 활동, 그 사람의 신청이 없거나 그 사람이 탈퇴했을 때(APPLICATION_NOT_FOUND)
     * @throws ForbiddenException 두 권한이 모두 없을 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun applicant(user: User, activityId: ActivityId, applicantId: UserId): ApplicantDetail {
        val scope = Scope.activity(activityId)
        if (!authorityService.allows(user, Permission.PARTICIPANT_VIEW, scope)) {
            authorityService.require(user, Permission.PARTICIPANT_DECIDE, scope)
        }
        val applicant = participationRepository.findApplicant(activityId, applicantId)
        val participation = applicant?.let { participationRepository.find(applicantId, activityId) }
        if (applicant == null || participation == null) throw applicationNotFound(activityId, applicantId)
        return ApplicantDetail(
            applicantView(applicant, activityOf(activityId), participation),
            ApplicationDetail(
                participation,
                applicationFormService.form(activityId),
                applicationFormService.answers(activityId, applicantId),
            ),
        )
    }

    private fun applicationNotFound(activityId: ActivityId, userId: UserId) =
        NotFoundException("신청을 찾을 수 없습니다", "Application not found: $activityId $userId", "APPLICATION_NOT_FOUND")

    /**
     * 신청자 목록(#117): 그 활동의 신청을 신청 순으로(탈퇴한 사람은 빼고). 기본 프로필(이름 · 핸들 · 사진)만 싣는다.
     * 운영자이거나 그 활동에서 participant.view가 있어야 한다.
     * @throws NotFoundException 없는 활동일 때
     * @throws ForbiddenException participant.view가 없을 때
     */
    // includePendingConfirmations가 false면(신청자 목록의 기본) 확인을 기다리는 참여 확인 요청을 뺀다: 선발 · 승인 대기와 섞지 않는다
    // (확인 요청은 confirmationRequests로 보고 decideConfirmation으로만 결정한다)
    @Throws(NotFoundException::class, ForbiddenException::class)
    @Transactional(readOnly = true)
    fun applicants(
        user: User,
        activityId: ActivityId,
        includePendingConfirmations: Boolean = true,
    ): List<ApplicantView> {
        authorityService.require(user, Permission.PARTICIPANT_VIEW, Scope.activity(activityId))
        val activity = activityOf(activityId)
        val participations = participationRepository.findApplications(activityId, forUpdate = false)
            .associateBy { it.userId }
        return participationRepository.findApplicants(activityId)
            .filter { includePendingConfirmations || !it.application.pendingConfirmation }
            .map { applicantView(it, activity, participations[it.userId]) }
    }

    /**
     * 신청을 승인하거나 거절한다(#117). 운영자이거나 그 활동에서 participant.decide가 있어야 한다. 승인은 정원(승인된 수)을 넘을 수 없다.
     * 승인 ↔ 거절은 오갈 수 있고 대기로 되돌리지는 않는다.
     * @throws NotFoundException 없는 활동, 그 사람의 신청이 없거나 그 사람이 탈퇴했을 때(APPLICATION_NOT_FOUND)
     * @throws ForbiddenException participant.decide가 없을 때
     * @throws ConflictException 정원이 찼을 때(FULL)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class)
    @Transactional
    fun decide(
        user: User,
        activityId: ActivityId,
        applicantId: UserId,
        status: ApprovalStatus,
        asTeam: Boolean = false,
    ): Decision {
        authorityService.require(user, Permission.PARTICIPANT_DECIDE, Scope.activity(activityId))
        // 결정은 열림 판정을 하지 않는다(숨긴 프로그램에서도 운영하는 사람이 결정한다). 잠근 뒤 그 사람의 기록과 (탈퇴하지 않은) 신청자를
        // 읽는다: 그 사이 빼거나 찜으로 바꿨으면 신청이 없다
        val activity = activityService.lockForJoining(activityId)
        val current = participationRepository.findForUpdate(applicantId, activityId)?.takeIf { it.application != null }
        val applicant = current?.let { participationRepository.findApplicant(activityId, applicantId) }
        if (current == null || applicant == null) {
            throw NotFoundException(
                "신청을 찾을 수 없습니다",
                "Application not found: $activityId $applicantId",
                "APPLICATION_NOT_FOUND",
            )
        }
        // 팀으로 지원한 대기 중인 신청은 팀 단위로 결정한다(계약 "호스트는 팀 단위로 승인하고 거절합니다"). 확정된 팀원 한 명을 따로 취소(거절)하거나
        // 거절된 팀원 한 명을 되살리는 것은 된다(계약 "호스트는 팀원 한 명만 따로 취소할 수 있습니다")
        if (!asTeam && current.teamId != null && current.application?.status == ApprovalStatus.PENDING) {
            throw ConflictException(
                "팀으로 지원한 신청은 팀 단위로 결정합니다",
                "Decide team member alone: $activityId $applicantId",
                "DECIDE_AS_TEAM",
            )
        }
        val at = now()
        val decided = current.decide(
            activity,
            status,
            user.id,
            at,
            participationRepository.countApproved(activityId, applicantId),
            approvedByTrack(activity, applicantId),
        )
        if (decided != current) participationRepository.save(decided, at)
        return Decision(
            applicantView(applicant.copy(application = checkNotNull(decided.application)), activity, decided),
            changed = decided != current,
            participation = decided,
        )
    }

    // 그 활동의 확정된 앱 참여 신청자(탈퇴한 사람은 빼고, 신청 순)와 그 사람의 해석된 구분 항목. 과제가 대상과 제출 현황을 정한다(인가는 부르는 쪽이 한다)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun confirmed(activityId: ActivityId): List<ConfirmedParticipant> {
        val activity = activityOf(activityId)
        val participations = participationRepository.findApplications(activityId, forUpdate = false)
            .filter { it.application?.status == ApprovalStatus.APPROVED }
            .associateBy { it.userId }
        return participationRepository.findApplicants(activityId).mapNotNull { applicant ->
            participations[applicant.userId]?.let {
                ConfirmedParticipant(
                    applicantView(applicant, activity, it),
                    activity.resolve(it.trackIds).tracks.map { track -> track.id },
                )
            }
        }
    }

    // 신청자 한 줄: 프로필 사진의 공개 주소, 지금 구분 항목, 선발 자리
    internal fun applicantView(applicant: Applicant, activity: Activity, participation: Participation?) = ApplicantView(
        applicant,
        uploadService.publicUrl(applicant.imageKey),
        participation?.trackIds.orEmpty(),
        participation?.position(activity),
        participation?.completion,
        participation?.teamId,
    )

    // 활동(열림 판정 없이: 숨긴 프로그램에서도 운영하는 사람이 본다)
    private fun activityOf(activityId: ActivityId): Activity =
        activityService.find(listOf(activityId), seoulNow())[activityId]
            ?.activity ?: throw NotFoundException("활동을 찾을 수 없습니다", "Activity not found: $activityId")

    /**
     * 호스트가 신청자의 구분 항목을 정한다(계약 "호스트가 배정", docs/api/participation.md "호스트가 구분 정하기"). 운영자이거나 그 활동에서
     * participant.decide가 있어야 한다. 골라 담기가 아닌 구분의 항목을 묶음마다 하나까지 넣고, 넣지 않은 구분은 비운다.
     * @return 정한 뒤 그 참가자의 항목(묶음 순서)
     * @throws NotFoundException 없는 활동, 그 사람의 신청이 없을 때(APPLICATION_NOT_FOUND)
     * @throws ForbiddenException participant.decide가 없을 때
     * @throws InvalidInputException 그 활동의 항목이 아니거나 골라 담기 구분의 항목일 때, 한 묶음에서 둘 이상
     */
    @Throws(NotFoundException::class, ForbiddenException::class, InvalidInputException::class)
    @Transactional
    fun assignTracks(
        user: User,
        activityId: ActivityId,
        participantId: UserId,
        trackIds: Collection<TrackId>,
    ): List<TrackId> {
        authorityService.require(user, Permission.PARTICIPANT_DECIDE, Scope.activity(activityId))
        val activity = activityService.lockForJoining(activityId)
        val current =
            participationRepository.findForUpdate(participantId, activityId)?.takeIf { it.application != null }
                ?: throw NotFoundException(
                    "신청을 찾을 수 없습니다",
                    "Application not found: $activityId $participantId",
                    "APPLICATION_NOT_FOUND",
                )
        val assigned = current.assign(activity, trackIds, approvedByTrack(activity, participantId))
        participationRepository.save(assigned, now())
        return assigned.trackIds
    }

    /**
     * 트랙마다 지금 확정된 수와 정원(호스트의 신청자 목록 요약, docs/api/activity.md "트랙 설정"): 골라 담기가 아닌 구분의 항목마다(묶음 · 항목 순서).
     * 인가는 부르는 쪽(신청자 목록)이 한다
     */
    @Transactional(readOnly = true)
    fun trackCounts(activityId: ActivityId): List<TrackCount> {
        val activity = activityOf(activityId)
        val approved = participationRepository.findApplications(activityId, forUpdate = false)
            .filter { it.application?.status == ApprovalStatus.APPROVED }
            .flatMap { it.trackIds }
            .groupingBy { it }
            .eachCount()
        return activity.trackGroups.filter { it.mode != io.wid.dearby.domain.activity.TrackMode.PICK }
            .flatMap { it.tracks }
            .map { TrackCount(it.id, it.name, it.capacity, approved[it.id] ?: 0) }
    }

    // 정원이 찬 트랙("지원할 때 고름" 구분의 정원을 둔 항목 가운데 확정된 수가 정원에 닿은 것). 활동 상세의 고르기가 신청 전에 막는 데 쓴다
    @Transactional(readOnly = true)
    fun fullTracks(activity: Activity): Set<TrackId> {
        val counts = approvedByTrack(activity, null)
        return activity.trackGroups.filter {
            it.mode == io.wid.dearby.domain.activity.TrackMode.APPLY
        }.flatMap { it.tracks }
            .filter { track -> track.capacity?.let { (counts[track.id] ?: 0) >= it } == true }
            .map { it.id }
            .toSet()
    }

    // 트랙마다 지금 확정된 수(except와 탈퇴한 사람은 빼고, docs/api/activity.md "트랙 설정"의 정원). 정원을 둔 트랙이 없으면 읽지 않는다.
    // 부르는 쪽이 활동 행을 신청 · 결정의 잠금으로 잡은 뒤라 그 사이 확정이 끼지 않는다
    internal fun approvedByTrack(activity: Activity, except: UserId?): Map<TrackId, Int> {
        if (activity.trackGroups.none { group -> group.tracks.any { it.capacity != null } }) return emptyMap()
        return participationRepository.findApplications(activity.id, forUpdate = false)
            .filter { it.application?.status == ApprovalStatus.APPROVED && it.userId != except }
            .flatMap { it.trackIds }
            .groupingBy { it }
            .eachCount()
    }

    // 앱 참여 활동(#117)에서 담기(PUT)는 신청을 대신하지 않는다: 신청 없이 지원함으로 담기는 409(신청 경로를 쓴다), 신청한 기록의 담은 방식
    // 바꾸기도 409(취소는 빼기 DELETE). 신청한 기록을 지원함 그대로 다시 담는 것(구분 바꾸기)은 된다. 찜 · 캘린더에만은 신청 없이 된다
    private fun requireSaveFitsJoinMode(activity: Activity, current: Participation?, saveType: SaveType) {
        if (activity.joining.mode == JoinMode.EXTERNAL) return
        val applied = current?.application != null
        if (saveType == SaveType.APPLIED && !applied) {
            throw ConflictException(
                "앱에서 참여하는 활동은 참여 신청으로 지원합니다",
                "Save APPLIED without application: ${activity.id}",
                "USE_APPLICATION",
            )
        }
        if (applied && saveType != SaveType.APPLIED) {
            throw ConflictException(
                "참여 신청한 활동은 담은 방식을 바꿀 수 없습니다(취소는 내 활동에서 빼기)",
                "Save type change with application: ${activity.id}",
                "APPLICATION_EXISTS",
            )
        }
    }

    // 신청을 둔 채 지원한 팀에서 빠질 때 팀 묶음을 푼다(Participation.leftTeam, docs/api/team.md "지원한 팀에서 빠질 때"). 그 팀으로 낸 신청이 아니면 그대로다
    @Transactional
    fun leaveTeam(userId: UserId, activityId: ActivityId, teamId: java.util.UUID) {
        val current = participationRepository.findForUpdate(userId, activityId) ?: return
        val left = current.leftTeam(teamId)
        if (left != current) participationRepository.save(left, now())
    }

    // 참가 기록을 지운다(내 활동에서 빼기, 캘린더 연동 해제). 고른 구분과 단계 기록도 함께 지워진다. 담지 않았으면 조용히 끝낸다.
    // 지운 기록이 있으면 true
    @Transactional
    fun remove(userId: UserId, activityId: ActivityId): Boolean = participationRepository.delete(userId, activityId)

    /**
     * 선발 단계의 결과를 남기거나 바꾼다(그 일정의 상태 선택지 하나). 사용자가 스스로 남기는 기록이다.
     * @throws NotFoundException 없는 일정일 때, 그 일정의 활동을 담지 않았을 때(MY_ACTIVITY_NOT_FOUND)
     * @throws ConflictException 지원함으로 담은 활동이 아닐 때(NOT_APPLIED), 지금 고른 구분의 일정이 아닐 때(STAGE_NOT_IN_MY_SCHEDULES)
     * @throws InvalidInputException 그 일정의 상태 선택지가 아닐 때
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    @Transactional
    fun record(userId: UserId, scheduleId: ScheduleId, statusOptionId: StatusOptionId): ParticipationView {
        val (activity, participation) = locked(userId, scheduleId)
        val at = now()
        val recorded = participation.record(activity, scheduleId, statusOptionId, at)
        participationRepository.saveRecord(userId, activity.id, recorded.records.single { it.scheduleId == scheduleId })
        // 탈락을 남겨 "참여했어요"(참가 확정)를 거뒀으면 그 칸도 저장한다(단계 기록만 쓰면 attended_at이 남아 계속 참가자로 읽힌다)
        if (recorded.attendedAt != participation.attendedAt) participationRepository.save(recorded, at)
        return view(userId, activity.id)
    }

    /**
     * 그 단계의 기록을 지운다(대기로 되돌리기: 탈락을 남긴 뒤의 되돌리기 포함). 기록이 없어도 된다.
     * @throws NotFoundException 없는 일정일 때, 그 일정의 활동을 담지 않았을 때(MY_ACTIVITY_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun clearRecord(userId: UserId, scheduleId: ScheduleId): ParticipationView {
        val (activity, _) = locked(userId, scheduleId)
        participationRepository.deleteRecord(userId, scheduleId)
        return view(userId, activity.id)
    }

    /**
     * 호스트가 참가자를 수료로 표시하거나(completed) 지운다(docs/api/participation.md "수료"). 운영자이거나 participant.decide가 있어야 한다.
     * userIds가 비어 있으면(한꺼번에 표시) 그 활동의 확정된 참가자 전원이다.
     * @return 바꾼 신청자들
     * @throws NotFoundException 없는 활동, 신청이 없는 사람(APPLICATION_NOT_FOUND)
     * @throws ConflictException 이벤트(NOT_PROGRAM), 바깥 신청 활동(NOT_APP_JOIN), 확정되지 않은 사람(NOT_CONFIRMED), 시작 전(PROGRAM_NOT_STARTED)
     */
    @Throws(NotFoundException::class, ForbiddenException::class, ConflictException::class)
    @Transactional
    fun setCompleted(
        user: User,
        activityId: ActivityId,
        userIds: Collection<UserId>,
        completed: Boolean,
    ): List<ApplicantView> {
        authorityService.require(user, Permission.PARTICIPANT_DECIDE, Scope.activity(activityId))
        val view = activityService.find(listOf(activityId), seoulNow())[activityId]
            ?: throw NotFoundException("활동을 찾을 수 없습니다", "Activity not found: $activityId")
        val activity = activityService.lockForJoining(activityId)
        val event = view.program.program.kind.mode == ProgramMode.EVENT
        val targets = if (userIds.isEmpty()) {
            participationRepository.findApplications(activityId, forUpdate = true)
                .filter { it.application?.status == ApprovalStatus.APPROVED }
        } else {
            userIds.distinct().map {
                participationRepository.findForUpdate(it, activityId)?.takeIf { p -> p.application != null }
                    ?: throw applicationNotFound(activityId, it)
            }
        }
        val at = now()
        val changed = targets.map {
            if (completed) it.complete(activity, event, user.id, at, seoulNow()) else it.copy(completion = null)
        }
        changed.zip(targets).filter { (after, before) ->
            after != before
        }.forEach { participationRepository.save(it.first, at) }
        val applicants = participationRepository.findApplicants(activityId).associateBy { it.userId }
        return changed.mapNotNull { p -> applicants[p.userId]?.let { applicantView(it, activity, p) } }
    }

    /**
     * 본인 기록으로 수료를 남기거나(completed) 지운다(수집한 활동, 계약 "수집한 프로그램은 참가자가 본인 기록으로 표시합니다").
     * @throws NotFoundException 담지 않은 활동(MY_ACTIVITY_NOT_FOUND)
     * @throws ConflictException 이벤트(NOT_PROGRAM), 앱 참여 활동(APP_JOIN_ACTIVITY), 참가자가 아닐 때(NOT_PARTICIPANT)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun setSelfCompleted(userId: UserId, activityId: ActivityId, completed: Boolean): ParticipationView {
        val activity = activityService.lockForRecord(activityId)
        val current = participationRepository.findForUpdate(userId, activityId) ?: throw notSaved(activityId)
        if (!completed && activity.joining.mode != JoinMode.EXTERNAL) {
            throw ConflictException(
                "앱에서 참여한 활동의 수료는 호스트가 표시합니다",
                "Self completion on app join: $activityId",
                "APP_JOIN_ACTIVITY",
            )
        }
        val updated = if (completed) {
            val view = views(listOf(current)).single()
            current.completeSelf(
                activity,
                view.activity.program.program.kind.mode == ProgramMode.EVENT,
                view.state.participant,
                now(),
            )
        } else {
            current.copy(completion = null)
        }
        if (updated != current) participationRepository.save(updated, now())
        return view(userId, activityId)
    }

    /**
     * "참여했어요"(지난 활동 추가, docs/api/participation.md "지난 활동 추가"): 끝난 활동 · 지난 기수도 참가 확정으로 담는다. 수집한 활동은
     * 본인 기록의 참가 확정과 수료 본인 기록, 호스트가 연 활동은 호스트에게 참여 확인 요청(대기)이다(Participation.attend).
     * trackIds가 null이면 고른 구분을 그대로 둔다.
     * @throws NotFoundException 없는 활동일 때
     * @throws ConflictException NOT_PROGRAM, USE_APPLICATION, APPLICATION_EXISTS, APPLICATION_REJECTED, ACTIVITY_CHANGED
     * @throws InvalidInputException 그 활동의 항목이 아닌 trackIds
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    @Transactional
    fun attend(userId: UserId, activityId: ActivityId, trackIds: Collection<TrackId>?, completed: Boolean): Attended =
        attend(userId, activityId, trackIds, completed, linking = false)

    /**
     * 운영자가 지난 활동 등록 요청을 그 활동에 이을 때(PastActivityService): 그 회원이 "참여했어요"를 누른 것과 같다. 다만 이벤트에는 수료를
     * 붙이지 않고(요청의 수료 여부를 버린다) 모집 중인 호스트 활동에도 참여 확인 요청을 낸다. 부르는 쪽이 트랜잭션을 연다.
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun attendForLink(userId: UserId, activityId: ActivityId, completed: Boolean): Attended =
        attend(userId, activityId, null, completed, linking = true)

    private fun attend(
        userId: UserId,
        activityId: ActivityId,
        trackIds: Collection<TrackId>?,
        completed: Boolean,
        linking: Boolean,
    ): Attended {
        val view = activityService.find(listOf(activityId), seoulNow())[activityId]
            ?: throw NotFoundException("활동을 찾을 수 없습니다", "Activity not found: $activityId")
        // 담기와 같은 잠금: 앱 참여 활동은 신청 · 결정과 같은 잠금, 수집한 활동은 사용자끼리 막지 않는 key share
        val appJoin = view.activity.joining.mode != JoinMode.EXTERNAL
        val activity = if (appJoin) {
            activityService.lockForJoining(
                activityId,
            )
        } else {
            activityService.lockForRecord(activityId)
        }
        if ((activity.joining.mode != JoinMode.EXTERNAL) != appJoin) {
            throw ConflictException("활동이 방금 바뀌었습니다. 다시 시도해 주세요", "Join mode changed: $activityId", "ACTIVITY_CHANGED")
        }
        val event = view.program.program.kind.mode == ProgramMode.EVENT
        val at = now()
        val current = participationRepository.findForUpdate(userId, activityId)
        val attended = Participation.attend(
            current,
            userId,
            activity,
            trackIds,
            completed && !(linking && event),
            event,
            if (linking) RecruitmentStatus.CLOSED else activity.recruitmentStatus(seoulNow()),
            at,
        )
        if (attended != current) participationRepository.save(attended, at)
        // 참여 확인 요청을 새로 냈는지(호스트에게 알린다). 이미 대기 중인 요청을 다시 보낸 것은 새 요청이 아니다
        val pending = { p: Participation? ->
            p?.application?.let { it.confirmationRequest && it.status == ApprovalStatus.PENDING } == true
        }
        return Attended(view(userId, activityId), requested = pending(attended) && !pending(current))
    }

    /**
     * "참여했어요"를 거둔다(수집한 활동): 참가 확정과 수료 본인 기록을 지운다. 지원함과 단계 기록은 남는다.
     * @throws NotFoundException 담지 않은 활동(MY_ACTIVITY_NOT_FOUND)
     * @throws ConflictException 호스트가 연 활동(APP_JOIN_ACTIVITY)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun unattend(userId: UserId, activityId: ActivityId): ParticipationView {
        val activity = activityService.lockForRecord(activityId)
        val current = participationRepository.findForUpdate(userId, activityId) ?: throw notSaved(activityId)
        val updated = current.unattend(activity)
        if (updated != current) participationRepository.save(updated, now())
        return view(userId, activityId)
    }

    /**
     * 호스트가 보는 참여 확인 요청(지난 활동 추가): 그 활동의 신청 가운데 "참여했어요"로 들어온 것, status(없으면 대기)인 것만 신청 순으로.
     * 운영자이거나 그 활동에서 participant.view가 있어야 한다.
     * @throws NotFoundException 없는 활동일 때
     * @throws ForbiddenException participant.view가 없을 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    @Transactional(readOnly = true)
    fun confirmationRequests(user: User, activityId: ActivityId, status: ApprovalStatus?): List<ApplicantView> =
        applicants(user, activityId).filter {
            it.applicant.application.confirmationRequest &&
                it.applicant.application.status == (status ?: ApprovalStatus.PENDING)
        }

    /**
     * 호스트가 참여 확인 요청을 확인(APPROVED) · 거절(REJECTED)한다. 확인하면 확정된 참가자가 되고 completed(null이면 요청한 대로)가 true면
     * 호스트 수료 표시를 붙인다(이벤트는 붙이지 않는다). 정원은 보지 않는다. 운영자이거나 participant.decide가 있어야 한다.
     * @throws NotFoundException 없는 활동, 참여 확인 요청이 없거나 그 사람이 탈퇴했을 때(CONFIRMATION_REQUEST_NOT_FOUND)
     * @throws ForbiddenException participant.decide가 없을 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    @Transactional
    fun decideConfirmation(
        user: User,
        activityId: ActivityId,
        requesterId: UserId,
        status: ApprovalStatus,
        completed: Boolean?,
    ): Decision {
        authorityService.require(user, Permission.PARTICIPANT_DECIDE, Scope.activity(activityId))
        val view = activityService.find(listOf(activityId), seoulNow())[activityId]
            ?: throw NotFoundException("활동을 찾을 수 없습니다", "Activity not found: $activityId")
        val activity = activityService.lockForJoining(activityId)
        val current = participationRepository.findForUpdate(requesterId, activityId)
        val applicant = current?.let { participationRepository.findApplicant(activityId, requesterId) }
        if (current == null || applicant == null || current.application?.confirmationRequest != true) {
            throw NotFoundException(
                "참여 확인 요청을 찾을 수 없습니다",
                "Confirmation request not found: $activityId $requesterId",
                "CONFIRMATION_REQUEST_NOT_FOUND",
            )
        }
        val at = now()
        val decided = current.decideConfirmation(
            status,
            completed,
            view.program.program.kind.mode == ProgramMode.EVENT,
            user.id,
            at,
        )
        if (decided != current) participationRepository.save(decided, at)
        return Decision(
            applicantView(applicant.copy(application = checkNotNull(decided.application)), activity, decided),
            changed = decided.application?.status != current.application?.status,
            participation = decided,
        )
    }

    // 하루 한 번 파기(#22, docs/api/auth.md "보관과 파기"): 탈퇴한 지 30일 지난 계정의 참가 기록(고른 구분·단계 기록 포함)
    @Transactional
    fun destroyWithdrawn(at: OffsetDateTime) {
        val destroyed = participationRepository.deleteOfUsersWithdrawnBefore(at - Retention.WITHDRAWN_CONTENT)
        // 지난 활동 등록 요청(개인 기록)도 같은 기한에 지운다
        val requests = pastActivityRepository.deleteOfUsersWithdrawnBefore(at - Retention.WITHDRAWN_CONTENT)
        log.info(
            "Retention participations: destroyed {} participations, {} past activity requests",
            destroyed,
            requests,
        )
    }

    // 단계 기록을 쓰기 전: 그 일정의 활동을 잠그고 읽은 뒤 내 참가 기록 행을 잠그고 읽는다(활동 → 참가 기록 순서)
    private fun locked(userId: UserId, scheduleId: ScheduleId): Pair<Activity, Participation> {
        val activityId = activityService.findIdBySchedule(scheduleId) ?: throw scheduleNotFound(scheduleId)
        // 활동을 잠그기 전에 그 일정이 지워졌으면 해석된 일정에 없으므로 남기기는 409, 지우기는 지울 것이 없다
        val activity = activityService.lockForRecord(activityId)
        val participation = participationRepository.findForUpdate(userId, activityId) ?: throw notSaved(activityId)
        return activity to participation
    }

    private fun view(userId: UserId, activityId: ActivityId): ParticipationView {
        val participation = participationRepository.find(userId, activityId) ?: throw notSaved(activityId)
        return views(listOf(participation)).single()
    }

    private fun views(userId: UserId): List<ParticipationView> = views(participationRepository.findAll(userId))

    // 담은 활동을 한 번에 읽어 같은 시각으로 상태를 계산한다. 담은 활동은 외래 키가 있어 늘 찾는다
    private fun views(participations: List<Participation>): List<ParticipationView> {
        val now = seoulNow()
        val activities = activityService.find(participations.map { it.activityId }, now)
        return participations.map {
            val activity = activities.getValue(it.activityId)
            ParticipationView(it, ParticipationState.of(activity.activity, it, now), activity)
        }
    }

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    // 상태의 기준 시각: 서울 벽시계 시각을 분까지(모집 상태와 같다, docs/api/activity.md "모집 상태")
    private fun seoulNow() = LocalDateTime.now(ParticipationState.SEOUL).truncatedTo(ChronoUnit.MINUTES)

    private fun scheduleNotFound(scheduleId: ScheduleId) =
        NotFoundException("일정을 찾을 수 없습니다", "Schedule not found: $scheduleId")

    private fun notSaved(activityId: ActivityId) =
        NotFoundException("담은 활동이 아닙니다", "My activity not found: $activityId", "MY_ACTIVITY_NOT_FOUND")

    private companion object {
        const val MAX_PAGE_SIZE = 100

        // 다음 일정이 가까운 순(다음 일정이 없으면 뒤, 같은 날이면 시각을 아는 것 먼저)
        val BY_NEXT: Comparator<ActivityRecordView> =
            compareBy<ActivityRecordView, LocalDate?>(nullsLast<LocalDate>()) { it.recordNext?.at?.date }
                .thenBy(nullsLast<LocalTime>()) { it.recordNext?.at?.time }
                .thenBy { it.recordId }

        // 참여 이력: 날짜 오름차순. 같은 날짜 안에서는 먼저 담은 것부터
        val BY_DATE: Comparator<ActivityRecordView> = compareBy<ActivityRecordView> { it.recordDate }
            .thenBy { it.recordSavedAt }
            .thenBy { it.recordId }

        // 홈: 참여 중 → 대기 중 → 선발 중 → 찜 → 끝남(ParticipationStatus의 순서), 같은 상태 안에서는 다음 일정이 가까운 순
        val BY_STATUS: Comparator<ActivityRecordView> = compareBy<ActivityRecordView> { it.recordStatus }.then(BY_NEXT)

        // 지난 활동: 끝난 날이 최근인 순
        val BY_END_DESC: Comparator<ActivityRecordView> =
            compareByDescending<ActivityRecordView> { it.recordPeriodEnd }.thenBy { it.recordId }
    }
}
