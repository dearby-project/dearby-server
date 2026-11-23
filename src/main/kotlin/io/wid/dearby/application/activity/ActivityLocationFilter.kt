package io.wid.dearby.application.activity

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.region.Region
import io.wid.dearby.domain.region.Regions
import java.text.Normalizer
import kotlin.math.roundToLong

// 거리 검색의 기준점(WGS84). 기기 위치는 요청에서만 받고 저장 · 로그에 남기지 않는다(계약 "지역 색인"). 소수 셋째 자리(약 110m)로 줄인 값만 쓴다
data class GeoPoint(val lat: Double, val lng: Double) {
    companion object {
        private const val MAX_LAT = 90.0
        private const val MAX_LNG = 180.0
        private const val PRECISION = 1_000.0

        // 소수 셋째 자리로 줄인 점. 범위 밖이면 null
        fun rounded(lat: Double, lng: Double): GeoPoint? {
            if (lat !in -MAX_LAT..MAX_LAT || lng !in -MAX_LNG..MAX_LNG) return null // NaN도 범위 밖이다
            return GeoPoint((lat * PRECISION).roundToLong() / PRECISION, (lng * PRECISION).roundToLong() / PRECISION)
        }

        // 쿼리 near의 글 "37.566,126.978"(위도,경도). 읽을 수 없으면 null
        fun parse(text: String): GeoPoint? {
            val parts = text.split(',').map { it.trim() }
            if (parts.size != 2) return null
            val lat = parts[0].toDoubleOrNull() ?: return null
            val lng = parts[1].toDoubleOrNull() ?: return null
            return rounded(lat, lng)
        }
    }
}

// 반경 안 거르기: 활동의 위치(activity_locations) 가운데 하나라도 center에서 radiusMeters 안이면 든다
data class NearFilter(val center: GeoPoint, val radiusMeters: Double)

/**
 * 활동 목록의 위치 거르기(지역 색인, docs/api/region-field.md "지역 색인"). 조건끼리는 모두 맞아야 하고(AND), regions 안의 값끼리는 하나만 맞으면 된다(OR).
 * - near: 반경 안(내 주변 · 조직 주변)
 * - regions: 시 · 도(Region.city가 null) 또는 시 · 도 + 시 · 군 · 구. onlineRegion은 region 값 "온라인"(온라인 묶음)이다
 * - online: true면 온라인 활동만, false면 온라인 활동을 뺀다
 * - sortByDistance: 거리 가까운 순(near가 있어야 한다)
 */
data class ActivityLocationFilter(
    val near: NearFilter? = null,
    val regions: List<Region> = emptyList(),
    val onlineRegion: Boolean = false,
    val online: Boolean? = null,
    val sortByDistance: Boolean = false,
) {
    val hasRegion: Boolean get() = regions.isNotEmpty() || onlineRegion

    companion object {
        val NONE = ActivityLocationFilter()

        const val DEFAULT_RADIUS_KM = 10.0
        const val MAX_RADIUS_KM = 100.0
        const val MAX_REGIONS = 20
        const val ONLINE = "온라인"
        const val SORT_DISTANCE = "distance"
        private const val METERS_PER_KM = 1_000.0
        private val RADIUS_KM = Math.ulp(0.0)..MAX_RADIUS_KM // 0보다 크고 100km까지

        // 지역 색인 조건이 있는지: region에 빈칸 아닌 값(시 · 도 · 시 · 군 · 구 · "온라인")이 있거나 online=true. online=false는 아니다.
        // 있으면 좌표 · 반경 · 거리 순을 버린다(ActivityLocationParams, 계약 "조건이 겹쳐 들어오면 지역 색인이 앞섭니다")
        fun hasRegionCondition(regions: List<String>?, online: Boolean?): Boolean =
            online == true || regions.orEmpty().any { value -> value.split(',').any { it.isNotBlank() } }

        /**
         * 쿼리 값으로 만든 조건. center는 near(기기 위치)나 nearOrganizationId(조직 좌표)에서 부르는 쪽이 정한 점이다.
         * region 값은 시 · 도 표기(약칭 · 정식 이름), "시 · 도 시 · 군 · 구"("충북 청주시"), "온라인"이고 쉼표로 여럿을 한 값에 넣어도 된다.
         * @throws InvalidInputException 반경이 0 이하 · 100km 초과이거나 기준점 없이 왔을 때, 모르는 region, 모르는 sort, 기준점 없는 sort=distance
         */
        @Throws(InvalidInputException::class)
        fun of(
            center: GeoPoint?,
            radiusKm: Double?,
            regions: List<String>?,
            online: Boolean?,
            sort: String?,
        ): ActivityLocationFilter {
            // NaN은 범위 비교가 모두 거짓이라 걸린다
            if (radiusKm != null && (center == null || radiusKm !in RADIUS_KM)) throw invalid("radiusKm")
            if (sort != null && sort != SORT_DISTANCE) throw invalid("sort")
            if (sort == SORT_DISTANCE && center == null) throw invalid("sort")
            val values = regions.orEmpty()
                .flatMap { it.split(',') }
                .map { Normalizer.normalize(it, Normalizer.Form.NFC).trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            if (values.size > MAX_REGIONS) throw invalid("region")
            val parsed = values.filter { it != ONLINE }.map { Regions.parse(it) ?: throw invalid("region") }
            return ActivityLocationFilter(
                near = center?.let { NearFilter(it, (radiusKm ?: DEFAULT_RADIUS_KM) * METERS_PER_KM) },
                regions = parsed.distinct(),
                onlineRegion = ONLINE in values,
                online = online,
                sortByDistance = sort == SORT_DISTANCE,
            )
        }

        // 기기 위치 같은 값을 메시지 · 로그에 싣지 않는다(칸 이름만)
        fun invalid(field: String) = InvalidInputException("요청 값이 올바르지 않습니다: $field")
    }
}

// 지역 목록의 활동 수(지역 색인). provinces는 시 · 도 약칭마다, cities는 시 · 도 + 시 · 군 · 구(Region.city가 있는 것)마다, online은 온라인 활동 수다.
// cityPrograms · onlinePrograms는 같은 활동이 딸린 프로그램(시리즈) 수로, 같은 region을 준 발견 목록의 줄 수(totalCount)와 같다(2026-11-24).
// 시 · 도의 프로그램 수는 ProgramService가 센다(RegionSummary.programCount). 활동이 없는 곳은 싣지 않는다
data class RegionActivityCounts(
    val provinces: Map<String, Int>,
    val cities: Map<Region, Int>,
    val online: Int,
    val cityPrograms: Map<Region, Int> = emptyMap(),
    val onlinePrograms: Int = 0,
) {
    companion object {
        val EMPTY = RegionActivityCounts(emptyMap(), emptyMap(), 0)
    }
}
