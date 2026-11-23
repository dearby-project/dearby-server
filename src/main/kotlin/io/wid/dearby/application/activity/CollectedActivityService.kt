package io.wid.dearby.application.activity

import io.wid.dearby.application.activity.required.ActivityRepository
import io.wid.dearby.application.activity.required.RecordedOptions
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.Track
import io.wid.dearby.domain.activity.TrackGroup
import io.wid.dearby.domain.activity.TrackGroupLabel
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.activity.TrackMode
import io.wid.dearby.domain.activity.TrackOverrides
import io.wid.dearby.domain.activity.cleaned
import io.wid.dearby.domain.collection.CollectedActivity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 자동 수집 반영이 활동에 하는 일 가운데 블록과 시간표에 딸린 것(docs/api/collection.md "블록이 대신하는 옛 일정", "트랙"):
// 블록이 대신할 옛 조각 일정 판정, 수집한 트랙 이름을 구분 항목에 잇기 · 쓰지 않게 된 트랙 지우기. 권한은 부르는 쪽(CollectionApplier)이 이미 봤다
@Service
class CollectedActivityService(
    private val activityRepository: ActivityRepository,
    private val recordedOptions: RecordedOptions,
) {

    /**
     * 수집한 블록이 대신할 옛 조각 일정(CollectedScheduleMerge.blockReplacements). 참가자가 고른 기록이 걸린 일정은 들지 않는다(계약 "참가자가 고른
     * 기록이 걸린 일정은 건드리지 않습니다"). 반영 전 미리 보기와 반영이 함께 쓴다. 권한은 부르는 쪽이 이미 봤다
     */
    @Transactional(readOnly = true)
    fun blockReplacements(activity: Activity, schedules: List<CollectedScheduleValue>): List<BlockReplacement> {
        val recorded = recordedOptions.find(activity.allSchedules().map { it.id }).keys
        return CollectedScheduleMerge.blockReplacements(activity, schedules, recorded)
    }

    // 자동 수집이 보는 활동(공개 여부와 관계없이). 없으면 null
    @Transactional(readOnly = true)
    fun findForCollection(id: ActivityId): Activity? = activityRepository.findByIds(listOf(id)).singleOrNull()

    /**
     * 수집한 시간표의 트랙 이름을 활동의 구분 항목에 잇는다(docs/api/collection.md "트랙"). 이름이 같은(대소문자 · 공백 정리) 구분 항목이 어느 구분에든
     * 있으면 그 항목이고, 없으면 골라 담기(PICK) 구분 "트랙"(종류 TRACK)에 항목으로 더한다(그 구분이 없으면 만든다). 이미 있는 구분 · 항목은 그대로다.
     * 권한은 부르는 쪽이 이미 봤다(수집 반영).
     * @return 트랙 이름의 열쇠(CollectedActivity.key) → 구분 항목 id
     * @throws NotFoundException 없는 활동일 때
     * @throws InvalidInputException 구분 · 항목 수가 상한을 넘을 때
     */
    @Throws(NotFoundException::class, InvalidInputException::class)
    @Transactional
    fun ensureCollectedTracks(id: ActivityId, names: Collection<String>): Map<String, TrackId> {
        val current =
            activityRepository.findForUpdate(id) ?: throw NotFoundException("활동을 찾을 수 없습니다", "Activity not found: $id")
        fun byKey(activity: Activity) = activity.trackGroups.flatMap { it.tracks }
            .associateBy({ CollectedActivity.key(it.name)!! }, { it.id })
        val known = byKey(current)
        val missing = names.mapNotNull { name -> cleaned(name).ifEmpty { null } }
            .distinctBy { CollectedActivity.key(it) }
            .filter { CollectedActivity.key(it) !in known }
        if (missing.isEmpty()) return known
        val added = missing.map {
            Track.create(UUID.randomUUID(), it, TrackOverrides.create(null, null, null, null, null, null))
        }
        val pick = current.trackGroups.indexOfFirst {
            it.mode == TrackMode.PICK && it.label == TrackGroupLabel.TRACK
        }
        val trackGroups = if (pick >= 0) {
            current.trackGroups.mapIndexed { index, group ->
                if (index == pick) group.copy(tracks = group.tracks + added) else group
            }
        } else {
            current.trackGroups + TrackGroup.create(
                UUID.randomUUID(),
                TrackGroupLabel.TRACK,
                COLLECTED_TRACK_GROUP_NAME,
                null,
                added,
                TrackMode.PICK,
            )
        }
        val activity = withTrackGroups(current, trackGroups)
        activityRepository.update(activity, OffsetDateTime.now(ZoneOffset.UTC))
        return byKey(activity)
    }

    /**
     * 골라 담기(PICK) 구분에서 trackIds의 항목을 지운다(수집 반영: 수집 항목만 쓰던 트랙을 이제 아무 시간표 항목도 쓰지 않을 때). 일정그룹이 대상으로
     * 붙인 항목과 다른 방식의 구분 항목은 지우지 않는다. 항목이 모두 빠진 구분은 지운다. 권한은 부르는 쪽이 이미 봤다
     */
    @Transactional
    fun removeUnusedPickTracks(id: ActivityId, trackIds: Set<TrackId>) {
        val current = activityRepository.findForUpdate(id) ?: return
        val targeted = current.scheduleGroups.flatMap { it.target.trackIds }.toSet()
        val removable = trackIds - targeted
        val trackGroups = current.trackGroups.mapNotNull { group ->
            if (group.mode != TrackMode.PICK || group.tracks.none { it.id in removable }) return@mapNotNull group
            group.tracks.filter { it.id !in removable }.takeIf { it.isNotEmpty() }?.let { group.copy(tracks = it) }
        }
        if (trackGroups == current.trackGroups) return
        activityRepository.update(withTrackGroups(current, trackGroups), OffsetDateTime.now(ZoneOffset.UTC))
    }

    // 구분만 바꾼 활동(수집 반영의 트랙 잇기 · 지우기)
    private fun withTrackGroups(current: Activity, trackGroups: List<TrackGroup>) = current.edit(
        programId = current.programId,
        name = current.name,
        recruitment = current.recruitment,
        period = current.period,
        place = current.place,
        applyUrl = current.applyUrl,
        officialUrl = current.officialUrl,
        eligibility = current.eligibility,
        preferredEligibility = current.preferredEligibility,
        fee = current.fee,
        benefits = current.benefits,
        scheduleGroups = current.scheduleGroups,
        trackGroups = trackGroups,
        stages = current.stages,
        joining = current.joining,
        description = current.description,
        descriptionSourceUrl = current.descriptionSourceUrl,
    )

    private companion object {
        const val COLLECTED_TRACK_GROUP_NAME = "트랙" // 수집한 시간표의 트랙을 더하는 골라 담기 구분
    }
}
