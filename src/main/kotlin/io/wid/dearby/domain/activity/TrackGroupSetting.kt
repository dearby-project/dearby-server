package io.wid.dearby.domain.activity

// 트랙 설정(docs/api/activity.md "트랙 설정"): 구분마다 "다른 트랙의 일정 가리기", "지원할 때 고름" 구분의 항목마다 정원.
// 활동 본문(PUT, 통째로 바꾸기)에 넣지 않고 따로 바꾼다: 이 칸을 모르는 관리 화면의 고치기가 지우지 않게(결과를 알리는 방식과 같은 까닭).
// 활동 고치기는 id가 같은 묶음 · 항목의 설정을 그대로 둔다(ActivityService.trackGroups)

// 묶음 하나의 설정: 가리기와 항목마다의 정원(빠진 항목은 정원 없음)
data class TrackGroupSetting(
    val groupId: TrackGroupId,
    val hideOtherTracks: Boolean,
    val capacities: Map<TrackId, Int?>,
)

/**
 * 트랙 설정을 통째로 바꾼 활동(빠진 묶음은 가리기를 끄고 정원을 비운다).
 * @throws io.wid.dearby.domain.InvalidInputException 이 활동에 없는 묶음, 그 묶음에 없는 항목, 같은 묶음을 두 번, 골라 담기 묶음의 가리기,
 *   "지원할 때 고름"이 아닌 묶음의 정원, 범위 밖 정원
 */
fun Activity.withTrackSettings(settings: List<TrackGroupSetting>): Activity {
    requireValid(isDistinct(settings.map { it.groupId }), "trackGroups.id")
    val byGroup = settings.associateBy { it.groupId }
    settings.forEach { setting ->
        val group = trackGroups.firstOrNull { it.id == setting.groupId }
        requireValid(group != null, "trackGroups.id")
        requireValid(setting.capacities.keys.all { id -> group!!.tracks.any { it.id == id } }, "trackGroups.tracks.id")
    }
    return copy(
        trackGroups = trackGroups.map { group ->
            val setting = byGroup[group.id]
            group.copy(
                hideOtherTracks = setting?.hideOtherTracks == true,
                tracks = group.tracks.map { it.copy(capacity = setting?.capacities?.get(it.id)) },
            )
        },
    )
}

// 가리기를 켠 묶음(참가자가 트랙에 속하는 구분만 켤 수 있다)
fun Activity.hidingGroups(): List<TrackGroup> = trackGroups.filter { it.hideOtherTracks }

/**
 * 가리기를 켠 구분에서 그 참가자(mine: 속한 항목)에게 보이는 대상인지(계약 "켜면 확정된 참가자에게는 공통인 것과 자기 트랙의 것만 보입니다",
 * "아직 트랙을 배정받지 않은 참가자에게는 공통인 것만"). 대상(target)이 가리는 구분의 항목을 붙였으면 그 가운데 내 항목이 있어야 한다.
 * 가리지 않는 구분의 항목은 보지 않는다(다른 트랙의 것도 보인다)
 */
fun Activity.showsTo(target: TrackTarget, mine: Collection<TrackId>): Boolean {
    val hiding = hidingGroups().associateBy { it.id }
    if (hiding.isEmpty()) return true
    val groupOf = groupOfTrack()
    return target.trackIds.filter { groupOf[it] in hiding }
        .groupBy { groupOf.getValue(it) }
        .values.all { tracks -> tracks.any { it in mine } }
}

// 그 참가자에게 보이는 일정그룹만 남긴 활동(가린 그룹의 일정이 빠진다). 구분과 항목 이름은 그대로다
fun Activity.hidingOtherTracks(mine: Collection<TrackId>): Activity =
    if (hidingGroups().isEmpty()) this else copy(scheduleGroups = scheduleGroups.filter { showsTo(it.target, mine) })
