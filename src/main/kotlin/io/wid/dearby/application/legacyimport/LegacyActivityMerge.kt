package io.wid.dearby.application.legacyimport

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.ScheduleGroup
import io.wid.dearby.domain.activity.Track
import io.wid.dearby.domain.activity.TrackGroup
import io.wid.dearby.domain.activity.TrackOverrides
import java.util.UUID

// 여러 옛 활동을 한 활동과 그 구분 항목으로 합친다(#240, docs/import-legacy.md "합치기"). DB를 보지 않는다.
// 구성원마다 LegacyActivityMapping으로 옮긴 뒤 칸마다 견준다: 모든 구성원의 값이 같으면 활동의 기본값이고, 하나라도 다르면 기본값을 비우고
// 항목마다 제 값으로 덮어쓴다("없음으로 덮어쓰기"가 없으므로 값이 없는 구성원은 덮어쓰지 않아 빈 기본값을 따른다).
// 항목이 덮어쓸 수 없는 칸: 모집 기간이 다르면 합치지 않고(한 활동의 조건이다), 링크가 다르면 옮기지 않고 notes에 적는다
internal object LegacyActivityMerge {

    class Merged(
        val recruitment: MomentRange,
        val period: MomentRange,
        val place: Place?,
        val applyUrl: String?,
        val officialUrl: String?,
        val eligibility: List<String>,
        val preferredEligibility: List<String>,
        val fee: String?,
        val scheduleGroups: List<ScheduleGroup>,
        val trackGroup: TrackGroup,
        val notes: List<String>,
    )

    /**
     * @throws InvalidInputException 구성원을 옮길 수 없거나 모집 기간이 서로 다를 때, 묶음 · 항목이 규칙에 걸릴 때
     */
    @Throws(InvalidInputException::class)
    fun merge(decision: MergeDecision, members: List<LegacyActivity>): Merged {
        val names = decision.tracks.map { it.name }
        val mapped = members.map(LegacyActivityMapping::map)
        val notes = names.zip(mapped).flatMap { (name, member) -> member.notes.map { "$name: $it" } }.toMutableList()
        if (mapped.map { it.recruitment }.distinct().size > 1) throw InvalidInputException("모집 기간이 서로 다름")

        val place = split(mapped.map { it.place }, null)
        val eligibility = split(mapped.map { it.eligibility }, emptyList())
        val preferred = split(mapped.map { it.preferredEligibility }, emptyList())
        val fee = split(mapped.map { it.fee }, null)
        val period = split(mapped.map { it.period }, MomentRange.UNKNOWN)
        // 일정은 id만 다르고 내용이 같으면 같은 일정이다. 모든 구성원에 있는 일정이 기본 일정이고 나머지는 그 항목이 더하는 일정이다
        val contents = mapped.map { member -> member.schedules.map(::content) }
        // 한 구성원에 같은 일정이 두 번 있으면 기본 일정의 개수를 정할 수 없다
        if (contents.any { it.size != it.toSet().size }) throw InvalidInputException("내용이 같은 일정이 두 번 있는 구성원이 있음")
        val common = contents.first().filter { schedule -> contents.all { schedule in it } }.toSet()
        // 기본 일정은 항목 없는 일정그룹, 항목이 더하는 일정은 그 항목 하나를 붙인 일정그룹이다(대신하는 일정은 만들지 않는다)
        val base = mapped.first().schedules.filter { content(it) in common }
        val trackSchedules = mutableListOf<Pair<UUID, List<Schedule>>>()
        val tracks = mapped.indices.map { index ->
            val added = mapped[index].schedules.filter { content(it) !in common }
            // 더하는 일정은 기본 일정 뒤에 붙는다. 원래 기본 일정 사이나 앞에 있었으면 순서가 달라진다
            val order = mapped[index].schedules.map { content(it) in common }
            if (order.indexOf(false) in 0..<order.lastIndexOf(true)) {
                notes += "${names[index]}: 항목 일정이 기본 일정 뒤에 붙어 옛 순서와 다름"
            }
            if (added.size > TrackOverrides.MAX_SCHEDULE_COUNT) {
                notes += "${names[index]}: 항목 일정이 ${added.size}개라 앞의 ${TrackOverrides.MAX_SCHEDULE_COUNT}개만 옮김"
            }
            val trackId = UUID.randomUUID().also {
                trackSchedules += it to added.take(TrackOverrides.MAX_SCHEDULE_COUNT)
            }
            Track.create(
                trackId,
                names[index],
                TrackOverrides.create(
                    place.overrides[index],
                    eligibility.overrides[index],
                    preferred.overrides[index],
                    fee.overrides[index],
                    null,
                    period.overrides[index],
                ),
            )
        }
        return Merged(
            recruitment = mapped.first().recruitment,
            period = period.base,
            place = place.base,
            applyUrl = url(decision.applyUrl, mapped.map { it.applyUrl }, names, "신청 링크", notes),
            officialUrl = url(decision.officialUrl, mapped.map { it.officialUrl }, names, "공식 안내", notes),
            eligibility = eligibility.base,
            preferredEligibility = preferred.base,
            fee = fee.base,
            scheduleGroups = ScheduleGroup.of(base, trackSchedules, UUID::randomUUID),
            trackGroup = TrackGroup.create(
                UUID.randomUUID(),
                decision.trackGroup.label,
                decision.trackGroup.name,
                null,
                tracks,
            ),
            notes = notes,
        )
    }

    // 기본값과 항목마다의 덮어쓰기(null이면 덮어쓰지 않는다). 빈 값의 덮어쓰기는 TrackOverrides.create가 null로 맞춘다
    private class Split<T>(val base: T, val overrides: List<T?>)

    private fun <T> split(values: List<T>, empty: T): Split<T> =
        if (values.distinct().size == 1) Split(values.first(), values.map { null }) else Split(empty, values)

    // 결정 파일이 정한 링크, 없으면 모든 구성원이 같은 링크. 구성원의 링크가 서로 다르면 적어 둔다(결정 파일의 값이 없으면 비운다)
    private fun url(
        decided: String?,
        values: List<String?>,
        names: List<String>,
        name: String,
        notes: MutableList<String>,
    ): String? {
        if (values.distinct().size == 1) return decided ?: values.first()
        notes += "$name 주소가 항목마다 달라 ${if (decided != null) "결정 파일의 값을 씀" else "옮기지 않음"}: " +
            names.zip(values).joinToString(" · ") { (track, value) -> "$track ${value ?: "없음"}" }
        return decided
    }

    // id를 뺀 일정의 내용
    fun content(schedule: Schedule) = schedule.copy(id = NO_ID)

    val NO_ID = UUID(0, 0)
}
