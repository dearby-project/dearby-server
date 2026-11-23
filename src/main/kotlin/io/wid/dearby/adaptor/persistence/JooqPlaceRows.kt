package io.wid.dearby.adaptor.persistence

import io.wid.dearby.application.place.required.PlaceFill
import io.wid.dearby.application.place.required.PlaceRows
import io.wid.dearby.application.place.required.PlaceTable
import io.wid.dearby.application.place.required.UnlocatedPlace
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.util.UUID

// 기존 장소 채우기(docs/api/place.md "기존 장소 채우기")의 행 읽기 · 쓰기. 여러 표를 같은 모양으로 다뤄 생성된 jOOQ 표 대신 SQL 글로 쓴다
// (ActivityPlaceRegionFill과 같다). 쓰기는 빈 칸만 채우는 조건부 UPDATE라 그 사이 사람이 넣은 값을 덮지 않는다
@Repository
class JooqPlaceRows(private val dslContext: DSLContext) : PlaceRows {

    override fun findUnlocated(table: PlaceTable): List<UnlocatedPlace> {
        val columns = columnsOf(table)
        val missing = listOfNotNull(
            "${columns.lat} is null",
            columns.short?.let { "$it is null" },
            columns.region?.let { "$it is null" },
            // 시 · 군 · 구(세종은 없다)
            columns.city?.let { "($it is null and ${columns.region} is distinct from '$SEJONG')" },
        ).joinToString(" or ")
        val sql = "select ${columns.key} as row_key, ${columns.address} as address, ${columns.lat} as lat, " +
            "${columns.short ?: "null"} as short, ${columns.region ?: "null"} as region, " +
            "${columns.city ?: "null"} as city " +
            "from ${columns.table} where ${columns.address} is not null and ($missing)"
        return dslContext.fetch(sql).map(::unlocated)
    }

    override fun fill(table: PlaceTable, key: String, fill: PlaceFill): Boolean {
        val columns = columnsOf(table)
        val sets = mutableListOf<String>()
        val values = mutableListOf<Any?>()
        if (fill.lat != null && fill.lng != null) {
            // 좌표는 둘이 함께다(제약 num_nonnulls). 위도가 비어 있을 때만 둘 다 넣는다(오른쪽의 칸은 바꾸기 전 값이다)
            sets += "${columns.lat} = coalesce(${columns.lat}, ?)"
            sets += "${columns.lng} = case when ${columns.lat} is null then ? else ${columns.lng} end"
            values += fill.lat
            values += fill.lng
        }
        if (fill.short != null && columns.short != null) {
            sets += "${columns.short} = coalesce(${columns.short}, ?)"
            values += fill.short
        }
        if (fill.regionCode != null && columns.region != null) {
            sets += "${columns.region} = coalesce(${columns.region}, ?)"
            values += fill.regionCode
        }
        if (fill.regionCity != null && columns.city != null) {
            sets += "${columns.city} = coalesce(${columns.city}, ?)"
            values += fill.regionCity
        }
        if (sets.isEmpty()) return false
        val (where, keyValues) = whereOf(table, key)
        val sql = "update ${columns.table} set ${sets.joinToString(", ")} where $where"
        return dslContext.execute(sql, *(values + keyValues).toTypedArray()) > 0
    }

    private fun unlocated(record: Record) = UnlocatedPlace(
        key = record.get("row_key", String::class.java),
        address = record.get("address", String::class.java),
        lat = record.get("lat", Double::class.javaObjectType),
        short = record.get("short", String::class.java),
        regionCode = record.get("region", String::class.java),
        regionCity = record.get("city", String::class.java),
    )

    private fun whereOf(table: PlaceTable, key: String): Pair<String, List<Any>> = when (table) {
        PlaceTable.SCHEDULE_EXCEPTIONS -> {
            val (scheduleId, date) = key.split(KEY_SEPARATOR, limit = 2)
            "schedule_id = ? and occurrence_date = ?" to listOf(UUID.fromString(scheduleId), LocalDate.parse(date))
        }

        else -> "id = ?" to listOf(UUID.fromString(key))
    }

    private class Columns(
        val table: String,
        val key: String,
        val address: String,
        val lat: String,
        val lng: String,
        val short: String?,
        val region: String?,
        val city: String? = null,
    )

    private fun columnsOf(table: PlaceTable) = when (table) {
        PlaceTable.ACTIVITIES -> placeColumns("activities", "id::text", region = true)

        PlaceTable.ACTIVITY_TRACKS -> placeColumns("activity_tracks", "id::text", region = true)

        PlaceTable.ACTIVITY_SCHEDULES -> placeColumns("activity_schedules", "id::text", region = true)

        PlaceTable.SCHEDULE_EXCEPTIONS -> placeColumns(
            "activity_schedule_exceptions",
            "schedule_id::text || '$KEY_SEPARATOR' || occurrence_date::text",
            region = false,
        )

        PlaceTable.TIMETABLE_ITEMS -> Columns(
            "timetable_items",
            "id::text",
            "place_address",
            "place_lat",
            "place_lng",
            short = null,
            region = null,
        )

        // 조직은 도로명 주소, 없으면 지번 주소로 찾는다. 짧은 꼴 · 시 · 도 칸이 없다(지역은 주소 글자에서 따로 계산한다)
        PlaceTable.ORGANIZATIONS -> Columns(
            "organizations",
            "id::text",
            "coalesce(road_address, lot_address)",
            "latitude",
            "longitude",
            short = null,
            region = null,
        )
    }

    private fun placeColumns(table: String, key: String, region: Boolean) = Columns(
        table = table,
        key = key,
        address = "place_address",
        lat = "place_lat",
        lng = "place_lng",
        short = "place_short",
        region = "place_region_code".takeIf { region },
        city = "place_region_city".takeIf { region },
    )

    private companion object {
        const val KEY_SEPARATOR = "/"
        const val SEJONG = "세종" // 시 · 군 · 구가 없는 시 · 도(Regions.hasCities)
    }
}
