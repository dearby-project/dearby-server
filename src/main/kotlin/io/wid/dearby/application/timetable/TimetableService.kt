package io.wid.dearby.application.timetable

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.participation.ParticipationView
import io.wid.dearby.application.place.PlaceLocator
import io.wid.dearby.application.timetable.required.TimetableRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.Holiday
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Occurrence
import io.wid.dearby.domain.activity.OccurrenceChange
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.activity.TrackTarget
import io.wid.dearby.domain.activity.hidingOtherTracks
import io.wid.dearby.domain.activity.showsLink
import io.wid.dearby.domain.activity.showsTo
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.collection.CollectedActivity
import io.wid.dearby.domain.timetable.DayTime
import io.wid.dearby.domain.timetable.MyEntry
import io.wid.dearby.domain.timetable.MyItem
import io.wid.dearby.domain.timetable.MySchedule
import io.wid.dearby.domain.timetable.Timetable
import io.wid.dearby.domain.timetable.TimetableItem
import io.wid.dearby.domain.timetable.TimetableItemId
import io.wid.dearby.domain.timetable.TimetableItemKind
import io.wid.dearby.domain.timetable.TimetableView
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID

// 시간표(docs/api/timetable.md, 계약 "일정과 시간표", #109): 활동(이벤트)의 전체 시간이나 일정 하나를 나눈 세부 순서.
// activity(활동과 일정 · 구분), participation(내 구분, 확정된 참가자인지), authority(호스트인지)를 한 방향으로 부른다. 그쪽은 시간표를 모른다
@Service
class TimetableService(
    private val activityService: ActivityService,
    private val participationService: ParticipationService,
    private val authorityService: AuthorityService,
    private val timetableRepository: TimetableRepository,
    private val placeLocator: PlaceLocator,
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
        // 장소 정규화(docs/api/place.md "정규화"): 글자 주소만 있는 항목 장소에 좌표를 채운다. 바깥 API를 부를 수 있어 활동 행 잠금 앞에서 한다
        val locatedItems = draft.items.map {
            it.copy(place = placeLocator.locate(it.place, withShort = false, withRegion = false))
        }
        val activity = activityService.lockForJoining(activityId)
        val known = timetableRepository.find(listOf(activityId)).getValue(activityId).items.associateBy { it.id }
        val items = locatedItems.mapIndexed { index, item ->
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
                    // 수집으로 들어온 항목은 호스트가 고쳐도 수집 항목으로 남는다(다음 수집 반영이 수집값으로 맞춘다. 고치려면 정답 라벨로)
                    collected = known[id]?.collected == true,
                )
            }
        }
        val timetable = Timetable.of(activity, draft.view, items)
        timetableRepository.save(timetable, OffsetDateTime.now(ZoneOffset.UTC))
        return result(activityService.get(activityId, user), timetable, user)
    }

    /**
     * 그 활동의 시간표(권한 · 공개를 보지 않는다). 수집 반영이 옛 조각 일정을 지우기 전에 읽어 둔다(일정을 지우면 딸린 항목이 함께 지워진다)
     */
    @Transactional(readOnly = true)
    fun snapshot(activityId: ActivityId): Timetable = timetableRepository.find(listOf(activityId)).getValue(activityId)

    /**
     * 수집한 시간표를 반영한다(docs/api/collection.md "시간표 반영", docs/api/timetable.md "수집으로 들어온 항목"). 수집 반영(CollectionApplier)이
     * 활동을 만들거나 고치고 트랙을 이은 뒤 같은 트랜잭션에서 부른다. 권한은 부르는 쪽이 이미 봤다.
     * * 손으로 넣은 항목(collected가 아님)은 그대로 둔다. 수집 항목이 손 항목과 대상 · 시간이 겹치면 그 수집 항목을 넣지 않는다(손 항목이 이긴다).
     * * replaceCollected면 이미 있는 수집 항목을 이번 수집값으로 맞춘다: 짝이 지어진 것(CollectedTimetableRules.match)은 id와 담은 기록을 이어 쓰고,
     *   짝이 없는 것은 지운다. 아니면(이번 수집에 시간표가 없음) 이미 있는 수집 항목을 그대로 둔다.
     * * replaced(블록이 대신해 지운 옛 조각 일정)의 내용은 그 블록의 항목으로 옮기고, before(지우기 전 시간표)에서 그 일정에 딸렸던 손 항목도
     *   블록으로 옮긴다(같은 id, 담은 기록은 일정을 지울 때 이미 지워졌다).
     * * 기본 보기는 그대로이고, 시간표가 비어 있던 활동에 트랙 항목이 들어오면 격자다.
     * @throws InvalidInputException 블록을 찾지 못하거나 시작 날짜를 모를 때, 합친 시간표가 규칙(겹침 · 전체 시간 · 개수)에 맞지 않을 때
     */
    @Throws(InvalidInputException::class)
    @Transactional
    fun applyCollected(
        activityId: ActivityId,
        values: List<CollectedTimetableValue>,
        replaceCollected: Boolean,
        replaced: List<ReplacedSchedule>,
        before: Timetable?,
    ): CollectedTimetablePlan {
        val activity = activityService.lockForJoining(activityId)
        val current = timetableRepository.find(listOf(activityId)).getValue(activityId)
        val existing = current.items.filter { it.collected }
        val manual = current.items.filter { !it.collected }
        val wantedValues = if (replaceCollected) values else emptyList()
        val moved = CollectedTimetableRules.fromSchedules(
            replaced,
            (
                if (replaceCollected) {
                    wantedValues.map(CollectedTimetableRules::keyed)
                } else {
                    existing.mapNotNull {
                        CollectedTimetableRules.keyed(it, activity)
                    }
                }
                ),
        )
        val tracks = activity.trackGroups.flatMap { it.tracks }.associate { CollectedActivity.key(it.name)!! to it.id }
        val built = (wantedValues + moved).mapIndexed { index, value -> collectedItem(activity, value, tracks, index) }
        val matches = if (replaceCollected) {
            CollectedTimetableRules.match(
                (wantedValues + moved).map(CollectedTimetableRules::keyed),
                existing.map { CollectedTimetableRules.keyed(it, activity) },
            )
        } else {
            built.map { null }
        }
        val reusedIds = matches.mapNotNull { it?.let { index -> existing[index].id } }.toSet()
        val wanted = built.mapIndexed { index, item -> matches[index]?.let { item.copy(id = existing[it].id) } ?: item }
        val kept = if (replaceCollected) emptyList() else existing
        val carried = carriedItems(activity, replaced, before)
        val fixed = manual + carried
        val placedIndexes = wanted.indices.filterNot { index -> fixed.any { it.sameTargetOverlap(wanted[index]) } }
        val placed = placedIndexes.map { wanted[it] }
        val items = fixed + kept + placed
        val view = if (current.items.isEmpty() && items.any { it.trackIds.isNotEmpty() }) {
            TimetableView.GRID
        } else {
            current.view
        }
        timetableRepository.save(Timetable.of(activity, view, items), OffsetDateTime.now(ZoneOffset.UTC))
        return CollectedTimetablePlan(
            added = placed.count { it.id !in reusedIds },
            reused = placed.count { it.id in reusedIds },
            removed = if (replaceCollected) existing.count { it.id !in reusedIds } else 0,
            kept = fixed.size,
            fromSchedules = placedIndexes.count { it >= wantedValues.size },
            skipped = wanted.size - placed.size,
        )
    }

    /**
     * 반영하면 될 것의 수(미리 보기, 저장하지 않는다). activity는 반영 전 활동이고 블록 일정은 아직 없을 수 있어 블록 제목과 날짜가 붙은 시각으로 견준다
     */
    @Transactional(readOnly = true)
    fun previewCollected(
        activity: Activity,
        values: List<CollectedTimetableValue>,
        replaceCollected: Boolean,
        replaced: List<ReplacedSchedule>,
    ): CollectedTimetablePlan {
        val current = timetableRepository.find(listOf(activity.id)).getValue(activity.id)
        val replacedIds = replaced.map { it.schedule.id }.toSet()
        val existing = current.items.filter { it.collected && it.scheduleId !in replacedIds }
        val manual = current.items.filter { !it.collected }
        val existingKeys = existing.map { CollectedTimetableRules.keyed(it, activity) }
        val wantedValues = if (replaceCollected) values else emptyList()
        val wantedKeys = wantedValues.map(CollectedTimetableRules::keyed)
        val moved = CollectedTimetableRules.fromSchedules(
            replaced,
            if (replaceCollected) wantedKeys else existingKeys.filterNotNull(),
        )
        val all = wantedKeys + moved.map(CollectedTimetableRules::keyed)
        val matches = if (replaceCollected) CollectedTimetableRules.match(all, existingKeys) else all.map { null }
        // 옛 조각 일정에 딸린 손 항목은 반영 때 블록으로 옮겨지므로 블록 제목으로 견준다
        val blockOfReplaced = replaced.associate { it.schedule.id to CollectedActivity.key(it.blockTitle) }
        val manualKeys = manual.mapNotNull { item ->
            CollectedTimetableRules.keyed(item, activity)?.let { key ->
                item.scheduleId?.let(blockOfReplaced::get)?.let { key.copy(block = it) } ?: key
            }
        }
        val skipped = all.count { want ->
            manualKeys.any {
                it.block == want.block && it.tracks == want.tracks && it.start < want.end &&
                    want.start < it.end
            }
        }
        val reused = matches.count { it != null }
        return CollectedTimetablePlan(
            added = all.size - reused - skipped,
            reused = reused,
            removed = if (replaceCollected) existing.size - reused else 0,
            kept = manual.size,
            fromSchedules = moved.size,
            skipped = skipped,
        )
    }

    // 수집 항목 하나를 시간표 항목으로: 블록(또는 활동 기간)의 시작 날짜에서 센 {day, time}, 트랙 이름은 이어 둔 구분 항목
    private fun collectedItem(
        activity: Activity,
        value: CollectedTimetableValue,
        tracks: Map<String, TrackId>,
        index: Int,
    ): TimetableItem {
        val block = value.schedule?.let {
            CollectedTimetableRules.blockOf(activity, it)
                ?: throw InvalidInputException("요청 값이 올바르지 않습니다: timetable[$index].schedule")
        }
        val anchor = (if (block != null) block.from?.date else activity.period.from?.date)
            ?: throw InvalidInputException("요청 값이 올바르지 않습니다: timetable[$index].start")
        fun dayTime(at: LocalDateTime) =
            DayTime(ChronoUnit.DAYS.between(anchor, at.toLocalDate()).toInt(), at.toLocalTime())
        return TimetableItem.create(
            id = UUID.randomUUID(),
            scheduleId = block?.id,
            kind = value.kind,
            title = value.title,
            description = value.description,
            start = dayTime(value.start),
            end = dayTime(value.end),
            place = value.place,
            onlineUrl = null,
            trackIds = listOfNotNull(value.track?.let { tracks[CollectedActivity.key(it)] }),
            tags = emptyList(),
            label = null,
            audience = null,
            speakers = value.speakers,
            parts = emptyList(),
            sourceUrl = value.sourceUrl,
            collected = true,
        )
    }

    // 지운 옛 조각 일정에 딸렸던 손 항목을 블록으로 옮긴 것(시각은 블록의 시작 날짜에서 다시 센다). 블록 밖으로 나가면 옮기지 않는다
    private fun carriedItems(
        activity: Activity,
        replaced: List<ReplacedSchedule>,
        before: Timetable?,
    ): List<TimetableItem> {
        if (before == null) return emptyList()
        return replaced.flatMap { (blockTitle, schedule) ->
            val block = CollectedTimetableRules.blockOf(activity, blockTitle) ?: return@flatMap emptyList()
            val oldAnchor = schedule.from?.date ?: return@flatMap emptyList()
            val newAnchor = block.from?.date ?: return@flatMap emptyList()
            before.items.filter { it.scheduleId == schedule.id && !it.collected }.mapNotNull { item ->
                val shift = ChronoUnit.DAYS.between(newAnchor, oldAnchor).toInt()
                val start = item.start.day + shift
                val end = item.end.day + shift
                if (start < 0 || end > DayTime.MAX_DAY) return@mapNotNull null
                item.copy(
                    scheduleId = block.id,
                    start = DayTime(start, item.start.time),
                    end = DayTime(end, item.end.time),
                )
                    .takeIf { it.within(MomentRange(block.from, block.to)) }
            }
        }
    }

    // 대상이 똑같고(같은 전체 시간 · 같은 구분 항목) 시간이 겹치는지(시간표 규칙 "대상이 똑같은 항목끼리는 시간이 겹칠 수 없다")
    private fun TimetableItem.sameTargetOverlap(other: TimetableItem) = scheduleId == other.scheduleId &&
        trackIds.toSet() == other.trackIds.toSet() && start < other.end && other.start < end

    /**
     * 항목을 담는다(계약 "항목 담기": 신청이 아니고 정원도 없다). 확정된 참가자가, 자기가 대상인 골라 담는 항목을 담는다.
     * 같은 시간대에서는 하나만 담는다(라디오 단추처럼): 같은 전체 시간(같은 일정이나 활동)에서 이미 담은 골라 담는 항목 가운데 시간이
     * 일부라도 겹치는 것([s1,e1)과 [s2,e2)가 s1 < e2 && s2 < e1)을 같은 트랜잭션에서 빼고 담는다. 공통 · 내 구분의 항목은 담은 것이
     * 아니므로 빼지 않고 겹친다고만 알린다. 이미 담았으면 그대로다. 반복 일정의 항목은 모든 회차에 담긴다(시간표를 묶음에 한 번 적는다).
     * @return 담은 항목, 그 항목과 시간이 겹치는 내 다른 항목(뺀 것 제외), 대신 뺀 항목
     * @throws NotFoundException 없는 항목일 때(TIMETABLE_ITEM_NOT_FOUND)
     * @throws ConflictException 그 활동의 확정된 참가자가 아닐 때(NOT_PARTICIPANT)
     * @throws InvalidInputException 골라 담는 항목이 아니거나 내가 대상이 아닌 항목일 때
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    @Transactional
    fun pick(user: User, itemId: TimetableItemId): PickResult {
        val activityId = timetableRepository.findActivityId(itemId) ?: throw itemNotFound(itemId)
        // 활동 행을 key share로 잡아 그 사이 시간표 고치기(활동 행을 잠근다)가 이 항목을 지우지 못하게 한다
        val activity = activityService.lockForRecord(activityId)
        val mine = participantTracks(user, activityId)
        val timetable = timetableRepository.find(listOf(activityId)).getValue(activityId)
        val item = timetable.items.firstOrNull { it.id == itemId } ?: throw itemNotFound(itemId)
        if (!item.pickable(activity) || !item.appliesTo(activity, mine)) {
            throw InvalidInputException("골라 담는 항목이 아닙니다", "Not a pickable item: $itemId")
        }
        val sameWhole = timetable.items.filter { it.scheduleId == item.scheduleId }
        val before = timetableRepository.findPicks(user.id, listOf(activityId))
        val replaced = sameWhole
            .filter { it.id != itemId && it.id in before && it.kind == TimetableItemKind.ITEM }
            .filter { it.pickable(activity) && it.appliesTo(activity, mine) }
            .filter { it.start < item.end && item.start < it.end }
            .map { it.id }
        replaced.forEach { timetableRepository.unpick(user.id, it) }
        timetableRepository.pick(user.id, itemId, OffsetDateTime.now(ZoneOffset.UTC))
        val overlaps = MySchedule.of(activity, sameWhole, mine, before - replaced.toSet() + itemId)
            .filterIsInstance<MyItem>()
            .filter { it.item.id != itemId && it.item.kind == TimetableItemKind.ITEM }
            .filter { it.start < item.end && item.start < it.end }
        return PickResult(itemId, overlaps.map { it.item.id }, replaced)
    }

    /**
     * 담은 항목을 뺀다. 담지 않았거나 없는 항목이어도 그대로 끝난다. restore는 "되돌리기"에 쓴다: 담기가 대신 뺀 항목(replacedItemIds)을
     * 같은 트랜잭션에서 다시 담는다. 이때는 겹치는 것을 빼지 않는다(되돌리기 전 그대로). 다시 담을 수 없는 것(없는 항목, 같은 활동이
     * 아닌 항목, 골라 담는 항목이 아니거나 내가 대상이 아닌 항목, 확정된 참가자가 아님)은 말없이 건너뛴다
     */
    @Transactional
    fun unpick(user: User, itemId: TimetableItemId, restore: Collection<TimetableItemId> = emptyList()) {
        timetableRepository.unpick(user.id, itemId)
        if (restore.isNotEmpty()) {
            timetableRepository.findActivityId(itemId)?.let {
                restorePicks(user, it, itemId, restore)
            }
        }
    }

    // 되돌리기: 그 활동에서 restore의 항목을 다시 담는다(겹치는 것을 빼지 않는다). 다시 담을 수 없는 것은 건너뛴다
    private fun restorePicks(
        user: User,
        activityId: ActivityId,
        itemId: TimetableItemId,
        restore: Collection<TimetableItemId>,
    ) {
        val activity = activityService.lockForRecord(activityId)
        val mine = participantTracksOrNull(user, activityId) ?: return
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        timetableRepository.find(listOf(activityId)).getValue(activityId).items
            .filter { it.id in restore && it.id != itemId && it.pickable(activity) && it.appliesTo(activity, mine) }
            .forEach { timetableRepository.pick(user.id, it.id, now) }
    }

    /**
     * 그 활동의 "내 일정"(계약 "활동의 시간표"): 공통 항목, 내가 속한 구분 항목의 항목, 내가 담은 항목과, 고를 것이 남은 시간대.
     * 고를 항목의 제목은 싣지 않고 몇 개인지만 싣는다. 일정마다 한 줄기이고 날짜는 그 일정의 것(반복 일정이면 첫 회차)이다.
     * @throws NotFoundException 없는 활동이거나 그 프로그램이 viewer에게 열리지 않을 때
     * @throws ConflictException 확정된 참가자가 아닐 때(NOT_PARTICIPANT)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun mine(user: User, activityId: ActivityId): MyActivityTimetable {
        val activity = activityService.get(activityId, user)
        val state = participationService.find(user.id, activityId)?.state?.takeIf { it.participant }
            ?: throw notParticipant(activityId)
        val timetable = timetableRepository.find(listOf(activityId)).getValue(activityId)
        val picked = timetableRepository.findPicks(user.id, listOf(activityId))
        val byOwner = timetable.items.groupBy { it.scheduleId }
        val mine = state.resolved.tracks.map { it.id }
        val holidays = holidaysOf(activity.activity)
        fun block(schedule: Schedule?): MyBlock {
            val from = if (schedule == null) state.resolved.period.from else schedule.from
            return MyBlock(
                activity = activity,
                scheduleId = schedule?.id,
                title = schedule?.title,
                from = from,
                to = if (schedule == null) state.resolved.period.to else schedule.to,
                place = schedule?.place ?: state.resolved.place,
                onlineUrl = schedule?.onlineUrl,
                entries = MySchedule.of(activity.activity, byOwner.getValue(schedule?.id), mine, picked),
                makeup = schedule?.exceptions?.makeup == true,
                holiday = from?.let { moment -> holidays.firstOrNull { it.contains(moment.date) } },
            )
        }
        val blocks = listOfNotNull(byOwner[null]?.let { block(null) }) +
            state.resolved.schedules.filter { it.id in byOwner }.map(::block)
        return MyActivityTimetable(activity, blocks, picked.size)
    }

    /**
     * 내 시간표(계약 "내 시간표"): 확정된 참가자인 모든 활동의, from부터 to까지(그날 포함) 걸친 전체 시간과 그 안의 내 일정.
     * 활동 일정이 있는 활동은 일정의 회차마다, 없는 활동(이벤트)은 활동 기간이 한 칸이다. 시작 순서로 준다.
     * @throws InvalidInputException to가 from보다 앞서거나 기간이 MAX_DAYS일을 넘을 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun days(user: User, from: LocalDate, to: LocalDate): List<MyBlock> {
        if (to < from || ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: from, to")
        }
        val views = participationService.all(user.id).filter { it.state.participant }
        val activityIds = views.map { it.activity.activity.id }
        val timetables = timetableRepository.find(activityIds)
        val picked = timetableRepository.findPicks(user.id, activityIds)
        return views.flatMap { view ->
            val activity = view.activity.activity
            val resolved = view.state.resolved
            val byOwner = timetables.getValue(activity.id).items.groupBy { it.scheduleId }
            val mine = resolved.tracks.map { it.id }
            val holidays = holidaysOf(activity)
            fun block(schedule: Schedule?, occurrence: Occurrence, cancelled: Boolean = false): MyBlock {
                val change = occurrence.change
                return MyBlock(
                    activity = view.activity,
                    scheduleId = schedule?.id,
                    title = change?.title ?: schedule?.title,
                    from = occurrence.from,
                    to = occurrence.to,
                    place = change?.place ?: schedule?.place ?: resolved.place,
                    onlineUrl = change?.onlineUrl ?: schedule?.onlineUrl,
                    entries = MySchedule.of(activity, byOwner[schedule?.id].orEmpty(), mine, picked),
                    changed = change?.let(::changedFields).orEmpty(),
                    cancelled = cancelled,
                    makeup = schedule?.exceptions?.makeup == true,
                    holiday = holidays.firstOrNull { it.contains(occurrence.from.date) },
                )
            }
            val schedules = resolved.schedules.filter { it.phase == SchedulePhase.ACTIVITY && it.from != null }
            if (schedules.isEmpty()) {
                // 일정이 없는 활동(이벤트)은 활동 기간이 전체 시간이다
                listOfNotNull(resolved.period.from?.let { block(null, Occurrence(it, resolved.period.to)) })
            } else {
                schedules.flatMap { schedule ->
                    schedule.occurrencesWithCancelled(from).takeWhile { (it, _) -> it.from.date <= to }
                        .map { (occurrence, cancelled) -> block(schedule, occurrence, cancelled) }.toList()
                }
            }
        }.filter { block ->
            block.span()?.let { it.first.toLocalDate() <= to && it.second.toLocalDate() >= from } ==
                true
        }
            .sortedBy { it.span()!!.first }
    }

    // 확정된 참가자인 활동마다, 전체 시간마다(일정 id, 활동의 전체 시간은 null)의 "내 일정". 캘린더 내보내기가 일정의 설명에 적는다
    // (docs/api/calendar-feed.md). views는 그 사용자의 참가 기록이다(같은 시각으로 계산한 것을 넘겨 다시 읽지 않는다)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun myEntries(userId: UserId, views: List<ParticipationView>): Map<ActivityId, Map<ScheduleId?, List<MyEntry>>> {
        val participating = views.filter { it.state.participant }
        val activityIds = participating.map { it.activity.activity.id }
        val timetables = timetableRepository.find(activityIds)
        val picked = timetableRepository.findPicks(userId, activityIds)
        return participating.associate { view ->
            val activity = view.activity.activity
            val mine = view.state.resolved.tracks.map { it.id }
            activity.id to timetables.getValue(activity.id).items.groupBy { it.scheduleId }
                .mapValues { (_, items) -> MySchedule.of(activity, items, mine, picked) }
        }
    }

    // 홈의 "오늘" 카드(계약 "홈의 오늘과 내 활동"): 오늘(서울) 걸친 전체 시간마다 지금 진행 중인 항목과 다음 항목.
    // 진행 중인 것, 곧 시작하는 것, 끝난 것 순이다. 지금 · 다음이 고를 것이 남은 시간대면 제목 없이 몇 개인지만 든다
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun today(user: User): List<TodayCard> {
        val now = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)
        // 취소한 회차는 오늘 카드에 두지 않는다(진행되지 않는다. 내 시간표에는 "취소됨"으로 남는다)
        return days(user, now.toLocalDate(), now.toLocalDate()).filter { !it.cancelled }.map { block ->
            val (start, end) = block.span()!!
            val anchor = block.from!!.date
            val state = when {
                now < start -> TodayState.BEFORE
                now > end -> TodayState.ENDED
                else -> TodayState.LIVE
            }
            // 쉬는 시간도 지금 · 다음에 든다(지금은 점심)
            val current = block.entries.firstOrNull { it.start.on(anchor) <= now && now < it.end.on(anchor) }
                .takeIf { state == TodayState.LIVE }
            val next = block.entries.firstOrNull { it.start.on(anchor) > now }.takeIf { state != TodayState.ENDED }
            TodayCard(block, state, current, next)
        }.sortedBy { it.state.order }
    }

    // 활동의 쉬는 날(저장소가 모든 일정에 같은 목록을 붙인다, ScheduleExceptions). 일정이 하나도 없으면 빈 목록이다
    private fun holidaysOf(activity: Activity): List<Holiday> = activity.scheduleGroups.firstNotNullOfOrNull { group ->
        group.schedules.firstOrNull()
    }?.exceptions?.holidays.orEmpty()

    // 회차 하나만 바꾼 칸의 이름(응답의 칸 이름)
    private fun changedFields(change: OccurrenceChange): List<String> = listOfNotNull(
        "title".takeIf { change.title != null },
        "from".takeIf { change.fromTime != null },
        "to".takeIf { change.toTime != null },
        "place".takeIf { change.place != null },
        "onlineUrl".takeIf { change.onlineUrl != null },
    )

    // 그 활동의 확정된 참가자인 그 사람이 속한 구분 항목
    private fun participantTracks(user: User, activityId: ActivityId): List<TrackId> =
        participantTracksOrNull(user, activityId) ?: throw notParticipant(activityId)

    private fun participantTracksOrNull(user: User, activityId: ActivityId): List<TrackId>? =
        participationService.find(user.id, activityId)?.state?.takeIf {
            it.participant
        }?.resolved?.tracks?.map { it.id }

    private fun itemNotFound(itemId: TimetableItemId) =
        NotFoundException("시간표 항목을 찾을 수 없습니다", "Timetable item not found: $itemId", "TIMETABLE_ITEM_NOT_FOUND")

    private fun notParticipant(activityId: ActivityId) =
        ConflictException("참가가 확정된 활동이 아닙니다", "Not a participant: $activityId", "NOT_PARTICIPANT")

    // 접속 링크는 호스트(activity.edit)와 "모두에게 공개"인 활동의 누구나에게 모두, 확정된 참가자에게는 자기가 대상인 항목의 것만 보인다
    // (ParticipationService.linkViewer, 일정의 링크와 같은 규칙)
    // 다른 트랙의 일정 가리기(docs/api/activity.md "트랙 설정"): 확정된 참가자에게는 가린 구분에서 내 트랙의 항목과 일정만 싣는다
    private fun result(shown: ActivityView, all: Timetable, viewer: User?): TimetableResult {
        val hiding = participationService.hidingFor(viewer, shown.activity)
        val activity = hiding?.let { shown.copy(activity = shown.activity.hidingOtherTracks(it)) } ?: shown
        val timetable = hiding?.let { mine ->
            all.copy(items = all.items.filter { shown.activity.showsTo(TrackTarget(it.trackIds), mine) })
        } ?: all
        val online = timetable.items.filter { it.onlineUrl != null }
        val visible = if (online.isEmpty()) {
            emptyList()
        } else {
            val links = participationService.linkViewer(viewer, activity.activity)
            online.filter { activity.activity.showsLink(TrackTarget(it.trackIds), links) }
        }
        val participant =
            viewer?.let { participationService.find(it.id, activity.activity.id) }?.state?.participant == true
        val picked = if (participant) {
            timetableRepository.findPicks(
                viewer!!.id,
                listOf(activity.activity.id),
            )
        } else {
            emptySet()
        }
        return TimetableResult(activity, timetable, visible.map { it.id }.toSet(), participant, picked)
    }

    private companion object {
        const val MAX_DAYS = 31L
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

        // 오늘 카드의 순서: 진행 중, 곧 시작, 끝남
        val TodayState.order: Int
            get() = when (this) {
                TodayState.LIVE -> 0
                TodayState.BEFORE -> 1
                TodayState.ENDED -> 2
            }
    }
}
