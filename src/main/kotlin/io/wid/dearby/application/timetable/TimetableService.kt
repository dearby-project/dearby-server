package io.wid.dearby.application.timetable

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.timetable.required.TimetableRepository
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.timetable.Timetable
import io.wid.dearby.domain.timetable.TimetableItem
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 시간표(docs/api/timetable.md, 계약 "일정과 시간표", #109): 활동(이벤트)의 전체 시간이나 일정 하나를 나눈 세부 순서.
// activity(활동과 일정 · 구분), participation(내 구분, 확정된 참가자인지), authority(호스트인지)를 한 방향으로 부른다. 그쪽은 시간표를 모른다
@Service
class TimetableService(
    private val activityService: ActivityService,
    private val participationService: ParticipationService,
    private val authorityService: AuthorityService,
    private val timetableRepository: TimetableRepository,
) {

    /**
     * 활동의 시간표 전부("전체" 보기: 모든 대상의 모든 항목). 누구나 본다(활동 상세와 같다).
     * @throws NotFoundException 없는 활동이거나 그 프로그램이 viewer에게 열리지 않을 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(activityId: ActivityId, viewer: User?): TimetableResult {
        val activity = activityService.get(activityId, viewer)
        return result(activity, timetableRepository.find(listOf(activityId)).getValue(activityId), viewer)
    }

    /**
     * 시간표를 통째로 바꾼다(기본 보기와 항목 전부). 운영자이거나 그 활동에서 activity.edit이 있어야 한다. 본문의 항목 가운데 id가 있는 것은
     * 그 항목을 고치고(담은 기록이 남는다) 없는 것은 새로 만들며, 본문에 없는 항목은 지운다(그 항목을 담은 기록도 함께 지워진다).
     * 활동 행을 잠그고 읽으므로 같은 활동의 시간표 고치기 · 활동 고치기와 차례가 정해진다.
     * @throws NotFoundException 없는 활동일 때
     * @throws ForbiddenException activity.edit이 없을 때
     * @throws InvalidInputException 값이 규칙에 맞지 않을 때, 이 활동에 없는 항목 id · 일정 · 구분 항목을 보냈을 때, 대상이 같은 항목끼리
     *   시간이 겹칠 때, 항목이 전체 시간 밖일 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class, InvalidInputException::class)
    @Transactional
    fun replace(user: User, activityId: ActivityId, draft: TimetableDraft): TimetableResult {
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(activityId))
        val activity = activityService.lockForJoining(activityId)
        val known = timetableRepository.find(listOf(activityId)).getValue(activityId).items.map { it.id }.toSet()
        val items = draft.items.mapIndexed { index, item ->
            if (item.id != null && item.id !in known) {
                throw InvalidInputException("요청 값이 올바르지 않습니다: items[$index].id")
            }
            with(item) {
                TimetableItem.create(
                    id = id ?: UUID.randomUUID(),
                    scheduleId = scheduleId,
                    kind = kind,
                    title = title,
                    description = description,
                    start = start,
                    end = end,
                    place = place,
                    onlineUrl = onlineUrl,
                    trackIds = trackIds,
                    tags = tags,
                    label = label,
                    audience = audience,
                    speakers = speakers,
                    parts = parts,
                    sourceUrl = sourceUrl,
                )
            }
        }
        val timetable = Timetable.of(activity, draft.view, items)
        timetableRepository.save(timetable, OffsetDateTime.now(ZoneOffset.UTC))
        return result(activityService.get(activityId, user), timetable, user)
    }

    // 접속 링크는 호스트(activity.edit)에게 모두, 확정된 참가자에게는 자기가 대상인 항목의 것만 보인다
    private fun result(activity: ActivityView, timetable: Timetable, viewer: User?): TimetableResult {
        val online = timetable.items.filter { it.onlineUrl != null }
        val visible = when {
            viewer == null || online.isEmpty() -> emptyList()

            authorityService.allows(viewer, Permission.ACTIVITY_EDIT, Scope.activity(activity.activity.id)) -> online

            else -> {
                val mine = participationService.find(viewer.id, activity.activity.id)?.state
                    ?.takeIf { it.participant }?.resolved?.tracks?.map { it.id }
                online.filter { mine != null && it.appliesTo(activity.activity, mine) }
            }
        }
        return TimetableResult(activity, timetable, visible.map { it.id }.toSet())
    }
}
