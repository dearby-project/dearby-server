package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_LOCATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULE_GROUPS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACK_GROUPS
import io.wid.dearby.application.activity.ActivityLocationFilter
import io.wid.dearby.application.activity.GeoPoint
import io.wid.dearby.application.activity.NearFilter
import io.wid.dearby.domain.region.Region
import org.jooq.Condition
import org.jooq.Field
import org.jooq.impl.DSL.condition
import org.jooq.impl.DSL.exists
import org.jooq.impl.DSL.falseCondition
import org.jooq.impl.DSL.field
import org.jooq.impl.DSL.min
import org.jooq.impl.DSL.noCondition
import org.jooq.impl.DSL.or
import org.jooq.impl.DSL.select
import org.jooq.impl.DSL.selectOne
import org.jooq.impl.DSL.`val`
import org.jooq.impl.SQLDataType

// 활동 위치 거르기의 SQL(지역 색인, V88, docs/api/region-field.md "지역 색인"). 바깥 질의의 ACTIVITIES 행에 거는 조건이고
// 활동의 위치는 뷰 activity_locations(활동 장소, 구분 항목 장소, 활동 장소가 없으면 일정 장소)에서 읽는다.
// 거리는 contrib earthdistance(지구를 공으로 본 대원 거리, m): earth_box(중심, 반경) @> ll_to_earth(위도, 경도)가 GiST 색인을 타고
// earth_distance(…) <= 반경이 상자 모서리의 남는 곳을 걷어 낸다(earth_box만으로는 반경보다 조금 넓다)
internal object ActivityLocationConditions {

    private val LOCATIONS = ACTIVITY_LOCATIONS

    // 온라인 표시: 장소의 짧은 꼴이나 이름이 "온라인"(또는 online)으로 시작한다(docs/api/activity.md "장소": 온라인이면 짧은 꼴에 "온라인")
    private val ONLINE_PREFIXES = listOf("온라인%", "online%")

    // 위치 조건 모두(AND). 조건이 없으면 noCondition
    fun of(filter: ActivityLocationFilter): Condition = listOfNotNull(
        filter.near?.let(::near),
        region(filter).takeIf { filter.hasRegion },
        filter.online?.let { if (it) online() else online().not() },
    ).fold(noCondition(), Condition::and)

    // 위치 가운데 하나라도 반경 안. 뷰의 갈래마다 GiST 색인(activities_place_earth_idx 등)을 탄다
    fun near(near: NearFilter): Condition = ACTIVITIES.ID.`in`(
        select(LOCATIONS.ACTIVITY_ID)
            .from(LOCATIONS)
            .where(
                condition(
                    "earth_box(ll_to_earth({0}, {1}), {2}) @> ll_to_earth({3}, {4})",
                    `val`(near.center.lat),
                    `val`(near.center.lng),
                    `val`(near.radiusMeters),
                    LOCATIONS.LAT,
                    LOCATIONS.LNG,
                ),
            )
            .and(distanceTo(near.center).le(near.radiusMeters)),
    )

    // 기준점에서 가장 가까운 위치까지의 거리(m). 좌표가 있는 위치가 없으면 null
    fun distance(center: GeoPoint): Field<Double?> = field(
        select(min(distanceTo(center)))
            .from(LOCATIONS)
            .where(LOCATIONS.ACTIVITY_ID.eq(ACTIVITIES.ID))
            .and(LOCATIONS.LAT.isNotNull),
    )

    // 시 · 도(시 · 군 · 구가 없으면) · 시 · 도 + 시 · 군 · 구 가운데 하나라도 맞는 위치가 있거나, region에 "온라인"이 있으면 온라인 활동
    fun region(filter: ActivityLocationFilter): Condition {
        val places = if (filter.regions.isEmpty()) {
            falseCondition()
        } else {
            ACTIVITIES.ID.`in`(
                select(LOCATIONS.ACTIVITY_ID).from(LOCATIONS).where(or(filter.regions.map(::inRegion))),
            )
        }
        return if (filter.onlineRegion) places.or(online()) else places
    }

    // 위치 하나가 그 지역인지
    fun inRegion(region: Region): Condition = LOCATIONS.REGION_CODE.eq(region.province)
        .and(region.city?.let(LOCATIONS.REGION_CITY::eq) ?: noCondition())

    // 온라인 활동: 활동 장소나 구분 항목 장소가 온라인이거나, 활동 장소가 없고 일정 가운데 온라인(접속 링크 · "온라인" 장소)이 있다.
    // 오프라인 장소에 온라인 일정이 하나 섞인 활동은 온라인이 아니다(계약: 활동 장소, 없으면 일정)
    fun online(): Condition {
        val activity = onlineText(ACTIVITIES.PLACE_SHORT, ACTIVITIES.PLACE_NAME)
        val track = exists(
            selectOne().from(ACTIVITY_TRACKS)
                .join(ACTIVITY_TRACK_GROUPS).on(ACTIVITY_TRACK_GROUPS.ID.eq(ACTIVITY_TRACKS.GROUP_ID))
                .where(ACTIVITY_TRACK_GROUPS.ACTIVITY_ID.eq(ACTIVITIES.ID))
                .and(onlineText(ACTIVITY_TRACKS.PLACE_SHORT, ACTIVITY_TRACKS.PLACE_NAME)),
        )
        val noPlace = ACTIVITIES.PLACE_NAME.isNull
            .and(ACTIVITIES.PLACE_ADDRESS.isNull)
            .and(ACTIVITIES.PLACE_SHORT.isNull)
            .and(ACTIVITIES.PLACE_LAT.isNull)
        val schedule = exists(
            selectOne().from(ACTIVITY_SCHEDULES)
                .join(ACTIVITY_SCHEDULE_GROUPS).on(ACTIVITY_SCHEDULE_GROUPS.ID.eq(ACTIVITY_SCHEDULES.GROUP_ID))
                .where(ACTIVITY_SCHEDULE_GROUPS.ACTIVITY_ID.eq(ACTIVITIES.ID))
                .and(
                    ACTIVITY_SCHEDULES.ONLINE_URL.isNotNull
                        .or(onlineText(ACTIVITY_SCHEDULES.PLACE_SHORT, ACTIVITY_SCHEDULES.PLACE_NAME)),
                ),
        )
        return activity.or(track).or(noPlace.and(schedule))
    }

    // 빈 칸은 null이 아니라 거짓이다(not online()이 null에 걸려 오프라인 활동까지 빠지지 않게)
    private fun onlineText(short: Field<String?>, name: Field<String?>): Condition = or(
        ONLINE_PREFIXES.flatMap {
            listOf(short.isNotNull.and(short.likeIgnoreCase(it)), name.isNotNull.and(name.likeIgnoreCase(it)))
        },
    )

    private fun distanceTo(center: GeoPoint): Field<Double> = field(
        "earth_distance(ll_to_earth({0}, {1}), ll_to_earth({2}, {3}))",
        SQLDataType.DOUBLE,
        `val`(center.lat),
        `val`(center.lng),
        LOCATIONS.LAT,
        LOCATIONS.LNG,
    )
}
