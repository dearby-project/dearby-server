package io.wid.dearby.application.participation

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.participation.required.ParticipationRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.StatusOptionId
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.participation.EndReason
import io.wid.dearby.domain.participation.Participation
import io.wid.dearby.domain.participation.ParticipationState
import io.wid.dearby.domain.participation.ParticipationStatus
import io.wid.dearby.domain.participation.SaveType
import io.wid.dearby.domain.participation.SelectionStatus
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
class ParticipationService(
    private val participationRepository: ParticipationRepository,
    private val activityService: ActivityService,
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
        val views = views(userId)
            .filter { it.state.status != null && (statuses.isEmpty() || it.state.status in statuses) }
            .filter { dates == null || it.state.date in dates }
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

    // 프로필의 활동 섹션(시안 ㉗-a). 주인만 본다(다른 사람에게 보이기는 명함 이슈가 이 규칙을 가져다 쓴다).
    // 참여 중: 지원함으로 담았고 참여 중이거나 대기 중인 활동, 다음 일정이 가까운 순.
    // 지난 활동: 지원함으로 담았고 남은 선발 단계 없이 활동 기간이 끝난 활동, 끝난 날이 최근인 순. 탈락으로 남긴 활동,
    // 선발 단계가 남은 채 기간이 끝난 활동, 찜은 넣지 않는다(참여했다고 남긴 적이 없다)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun profileActivities(userId: UserId): ProfileActivities {
        val applied = views(userId).filter { it.participation.saveType == SaveType.APPLIED }
        return ProfileActivities(
            participating = applied
                .filter {
                    it.state.status == ParticipationStatus.PARTICIPATING ||
                        it.state.status == ParticipationStatus.WAITING
                }
                .sortedWith(BY_NEXT),
            past = applied
                .filter {
                    it.state.endReason == EndReason.PERIOD_OVER && it.state.selectionStatus == SelectionStatus.DONE
                }
                .sortedWith(BY_END_DESC),
        )
    }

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
        val activity = activityService.lockForRecord(activityId)
        val at = now()
        val saved = participationRepository.find(userId, activityId)?.save(activity, saveType, trackIds)
            ?: Participation.create(userId, activity, saveType, trackIds, at)
        participationRepository.save(saved, at)
        return view(userId, activityId)
    }

    // 참가 기록을 지운다(내 활동에서 빼기, 캘린더 연동 해제). 고른 구분과 단계 기록도 함께 지워진다. 담지 않았으면 조용히 끝낸다
    @Transactional
    fun remove(userId: UserId, activityId: ActivityId) {
        participationRepository.delete(userId, activityId)
    }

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
        val recorded = participation.record(activity, scheduleId, statusOptionId, now())
        participationRepository.saveRecord(userId, activity.id, recorded.records.single { it.scheduleId == scheduleId })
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

    // 하루 한 번 파기(#22, docs/api/auth.md "보관과 파기"): 탈퇴한 지 30일 지난 계정의 참가 기록(고른 구분·단계 기록 포함)
    @Transactional
    fun destroyWithdrawn(at: OffsetDateTime) {
        val destroyed = participationRepository.deleteOfUsersWithdrawnBefore(at - Retention.WITHDRAWN_CONTENT)
        log.info("Retention participations: destroyed {} participations", destroyed)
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
        val BY_NEXT: Comparator<ParticipationView> =
            compareBy<ParticipationView, LocalDate?>(nullsLast<LocalDate>()) { it.state.next?.at?.date }
                .thenBy(nullsLast<LocalTime>()) { it.state.next?.at?.time }
                .thenBy { it.participation.activityId }

        // 참여 이력: 날짜 오름차순. 같은 날짜 안에서는 먼저 담은 것부터
        val BY_DATE: Comparator<ParticipationView> = compareBy<ParticipationView> { it.state.date }
            .thenBy { it.participation.savedAt }
            .thenBy { it.participation.activityId }

        // 홈: 참여 중 → 대기 중 → 선발 중 → 찜 → 끝남(ParticipationStatus의 순서), 같은 상태 안에서는 다음 일정이 가까운 순
        val BY_STATUS: Comparator<ParticipationView> = compareBy<ParticipationView> { it.state.status }.then(BY_NEXT)

        // 지난 활동: 끝난 날이 최근인 순
        val BY_END_DESC: Comparator<ParticipationView> =
            compareByDescending<ParticipationView> {
                it.state.resolved.period.to?.date
            }.thenBy { it.participation.activityId }
    }
}
