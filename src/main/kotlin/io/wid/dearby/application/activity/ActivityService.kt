package io.wid.dearby.application.activity

import io.wid.dearby.application.activity.required.ActivityRepository
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.StatusOption
import io.wid.dearby.domain.activity.Track
import io.wid.dearby.domain.activity.TrackGroup
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.activity.TrackOverrides
import io.wid.dearby.domain.activity.TrackSchedule
import io.wid.dearby.domain.program.ProgramId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 활동(docs/api/activity.md, #95): 조회(한 건·프로그램별 목록)와 관리자의 만들기·고치기·지우기. program을 한 방향으로 부르고
// (프로그램별 목록의 프로그램 확인) program은 activity를 모른다. 바꾸는 규칙은 Activity·Schedule에 있고 여기서는
// 불러오기·잠금, 본문의 id가 가리키는 일정·구분 찾기, 메서드 부르기, 저장과 트랜잭션만 한다(#35).
// 없는 프로그램과 같은 이름은 DB 제약이 막는다(저장소가 400·409로 바꾼다).
// 조회는 활동, 일정, 상태 선택지를 차례로 읽으므로 한 시점의 DB를 보게 한다(REPEATABLE_READ, ProgramService와 같다).
// 격리 수준은 트랜잭션을 여는 쪽이 정하므로, 다른 서비스가 자기 트랜잭션 안에서 이 조회를 부를 때는 그쪽이 REPEATABLE_READ로 열어야 한다
@Service
class ActivityService(private val activityRepository: ActivityRepository, private val programService: ProgramService) {

    /**
     * id로 찾은 활동.
     * @throws NotFoundException 없는 활동일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(id: ActivityId): Activity = activityRepository.findById(id) ?: throw notFound(id)

    /**
     * 그 프로그램에 딸린 활동을 최근에 만든 순으로 한 쪽(page는 0부터)과 전체 수.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     * @throws NotFoundException 없는 프로그램일 때
     */
    @Throws(InvalidInputException::class, NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun listByProgram(programId: ProgramId, page: Int, size: Int): ActivityPage {
        if (page < 0) throw InvalidInputException("요청 값이 올바르지 않습니다: page")
        if (size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        programService.get(programId)
        return ActivityPage(
            activityRepository.findPage(programId, page.toLong() * size, size),
            activityRepository.count(programId),
        )
    }

    /**
     * 활동을 만든다. 활동·일정·상태 선택지·구분 묶음·항목의 id와 만든 시각은 서버가 정한다.
     * @throws InvalidInputException 값이 규칙에 맞지 않을 때, 일정·선택지·묶음·항목에 id를 보냈을 때, 항목 일정의 replaces가
     *   기본 일정 밖일 때, 프로그램이 없을 때
     * @throws ConflictException 그 프로그램에 같은 이름의 활동이 있을 때(ACTIVITY_NAME_TAKEN)
     */
    @Throws(InvalidInputException::class, ConflictException::class)
    @Transactional
    fun create(activityDraft: ActivityDraft): Activity {
        val baseSchedules = schedules(activityDraft.schedules, emptyList())
        val activity = with(activityDraft) {
            Activity.create(
                id = UUID.randomUUID(),
                programId = programId,
                name = name,
                recruitment = recruitment,
                period = period,
                place = place,
                applyUrl = applyUrl,
                officialUrl = officialUrl,
                eligibility = eligibility,
                fee = fee,
                benefits = benefits,
                schedules = baseSchedules,
                trackGroups = trackGroups(trackGroups, emptyList(), baseSchedules),
            )
        }
        activityRepository.create(activity, now())
        return activity
    }

    /**
     * 활동의 값을 모두 바꾼다. 활동 행을 잠그고 읽으므로 동시에 고쳐도 차례로 저장된다. 본문의 일정·선택지 가운데 id가 있는 것은
     * 그 행을 고치고(id가 그대로 남는다) 없는 것은 새로 만들며, 본문에 없는 일정·선택지는 지운다.
     * 구분 묶음·항목·항목 일정도 같다(id는 원래 있던 부모 안에서만 찾는다).
     * @throws NotFoundException 없는 활동일 때
     * @throws InvalidInputException 값이 규칙에 맞지 않을 때, 이 활동에 없는 일정·선택지·묶음·항목 id를 보냈을 때, 프로그램이 없을 때
     * @throws ConflictException 그 프로그램에 같은 이름의 다른 활동이 있을 때(ACTIVITY_NAME_TAKEN)
     */
    @Throws(NotFoundException::class, InvalidInputException::class, ConflictException::class)
    @Transactional
    fun update(id: ActivityId, activityDraft: ActivityDraft): Activity {
        val current = activityRepository.findForUpdate(id) ?: throw notFound(id)
        val baseSchedules = schedules(activityDraft.schedules, current.schedules)
        val activity = with(activityDraft) {
            current.edit(
                programId = programId,
                name = name,
                recruitment = recruitment,
                period = period,
                place = place,
                applyUrl = applyUrl,
                officialUrl = officialUrl,
                eligibility = eligibility,
                fee = fee,
                benefits = benefits,
                schedules = baseSchedules,
                trackGroups = trackGroups(trackGroups, current.trackGroups, baseSchedules),
            )
        }
        activityRepository.update(activity, now())
        return activity
    }

    /**
     * 활동을 지운다. 일정과 상태 선택지도 함께 지워진다.
     * @throws NotFoundException 없는 활동일 때
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun delete(id: ActivityId) {
        if (!activityRepository.delete(id)) throw notFound(id)
    }

    // 본문의 일정을 도메인 일정으로 바꾼다. id가 있으면 지금 일정(current)에서 찾고(없으면 400) 없으면 새 id를 준다
    private fun schedules(drafts: List<ScheduleDraft>, current: List<Schedule>): List<Schedule> {
        val known = current.associateBy { it.id }
        return drafts.mapIndexed { index, draft -> schedule(draft, known, "schedules[$index]") }
    }

    // 일정 하나. 상태 선택지도 같은 방식인데, 고치는 일정의 선택지 안에서만 찾는다(다른 일정의 선택지를 옮겨 올 수 없다)
    private fun schedule(draft: ScheduleDraft, known: Map<ScheduleId, Schedule>, path: String): Schedule {
        val existing = draft.id?.let { known[it] ?: throw unknownId("$path.id") }
        val knownOptions = existing?.statusOptions.orEmpty().map { it.id }.toSet()
        return Schedule.create(
            id = existing?.id ?: UUID.randomUUID(),
            phase = draft.phase,
            title = draft.title,
            from = draft.from,
            to = draft.to,
            dateLabel = draft.dateLabel,
            statusOptions = draft.statusOptions.mapIndexed { optionIndex, option ->
                if (option.id != null && option.id !in knownOptions) {
                    throw unknownId("$path.statusOptions[$optionIndex].id")
                }
                StatusOption.create(option.id ?: UUID.randomUUID(), option.kind, option.label)
            },
        )
    }

    // 본문의 구분 묶음을 도메인 묶음으로 바꾼다. id는 일정과 같은 방식으로 찾되 원래 있던 부모 안에서만 찾는다:
    // 묶음은 이 활동, 항목은 같은 묶음, 항목 일정은 같은 항목(다른 묶음·항목이나 기본 일정으로 옮길 수 없다).
    // 항목 일정의 replaces(본문 기본 일정의 자리)는 그 자리의 기본 일정 id로 바꾼다(baseSchedules는 이미 id를 정한 기본 일정)
    private fun trackGroups(
        drafts: List<TrackGroupDraft>,
        current: List<TrackGroup>,
        baseSchedules: List<Schedule>,
    ): List<TrackGroup> {
        val known = current.associateBy { it.id }
        return drafts.mapIndexed { index, draft ->
            val path = "trackGroups[$index]"
            val existing = draft.id?.let { known[it] ?: throw unknownId("$path.id") }
            val knownTracks = existing?.tracks.orEmpty().associateBy { it.id }
            TrackGroup.create(
                id = existing?.id ?: UUID.randomUUID(),
                label = draft.label,
                name = draft.name,
                icon = draft.icon,
                tracks = draft.tracks.mapIndexed { trackIndex, track ->
                    track(track, knownTracks, baseSchedules, "$path.tracks[$trackIndex]")
                },
            )
        }
    }

    private fun track(
        draft: TrackDraft,
        known: Map<TrackId, Track>,
        baseSchedules: List<Schedule>,
        path: String,
    ): Track {
        val existing = draft.id?.let { known[it] ?: throw unknownId("$path.id") }
        val knownSchedules = existing?.overrides?.schedules.orEmpty().map { it.schedule }.associateBy { it.id }
        val overrides = draft.overrides
        return Track.create(
            id = existing?.id ?: UUID.randomUUID(),
            name = draft.name,
            overrides = TrackOverrides.create(
                place = overrides.place,
                eligibility = overrides.eligibility,
                fee = overrides.fee,
                benefits = overrides.benefits,
                period = overrides.period,
                schedules = overrides.schedules.mapIndexed { index, scheduleDraft ->
                    val schedulePath = "$path.overrides.schedules[$index]"
                    val replaces = scheduleDraft.replaces?.let {
                        baseSchedules.getOrNull(it)?.id ?: throw unknownId("$schedulePath.replaces")
                    }
                    TrackSchedule(schedule(scheduleDraft.schedule, knownSchedules, schedulePath), replaces)
                },
            ),
        )
    }

    private fun unknownId(field: String) = InvalidInputException("요청 값이 올바르지 않습니다: $field")

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private fun notFound(id: ActivityId) = NotFoundException("활동을 찾을 수 없습니다", "Activity not found: $id")

    private companion object {
        const val MAX_PAGE_SIZE = 100
    }
}
