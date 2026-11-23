package io.wid.dearby.adaptor.geocoding

import io.wid.dearby.application.place.required.BuildingId
import io.wid.dearby.application.place.required.GeocodedPlace
import io.wid.dearby.application.place.required.PlaceCandidate
import io.wid.dearby.application.place.required.PlaceDetails
import io.wid.dearby.application.place.required.PlaceDirectory
import io.wid.dearby.application.place.required.PlaceDong
import io.wid.dearby.application.place.required.PlaceFeatures
import io.wid.dearby.application.place.required.PlaceGeocoder
import io.wid.dearby.application.place.required.PlaceSearch
import io.wid.dearby.application.place.required.PlaceSource
import io.wid.dearby.application.place.required.PlaceUnit
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.region.Regions
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import java.time.Duration
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

// 사업자 등록 없이 개인 키로 쓰는 공공 서비스로 장소를 찾는다(D-48, docs/api/place.md):
// 검색은 행정안전부 도로명주소 검색 API, 좌표는 같은 곳의 좌표제공 API(UTM-K → WGS84). 키가 없거나 응답이 없으면 OSM Nominatim.
// 자동완성은 도로명주소 검색만 쓰고(Nominatim은 초당 1회라 Enter 검색에만), 상세주소(동 · 층 · 호)는 같은 곳의 상세주소 API다.
// 브이월드 지오코더는 결과를 저장할 수 없어(이용 조건) 쓰지 않는다. 브이월드는 클라이언트의 지도 배경 타일에만 쓴다.
// 정규화(geocode)는 확실할 때만 찾은 것으로 친다(1세대 수집기 PlaceResolver와 같은 생각): 도로명주소 검색 결과가 하나이거나 주소가 글자 그대로
// 같은 것, Nominatim은 건물 · 장소 수준(place_rank 28 이상)이고 시 · 도가 맞는 것. 길 하나만 찾은 결과는 핀이 크게 어긋날 수 있어 버린다
@Component
@EnableConfigurationProperties(PlaceProperties::class)
class PublicPlaceService(private val properties: PlaceProperties, restClientBuilder: RestClient.Builder) :
    PlaceDirectory,
    PlaceGeocoder {

    private val log = LoggerFactory.getLogger(javaClass)
    private val juso = JusoClient(restClientBuilder.clone().build(), properties)
    private val nominatim = NominatimClient(restClientBuilder.clone(), properties)
    private val searches = ExpiringCache<String, PlaceSearch>(SEARCH_TTL, CACHE_SIZE)
    private val geocodes = ExpiringCache<String, GeocodedPlace?>(GEOCODE_TTL, CACHE_SIZE)
    private val detailCache = ExpiringCache<String, PlaceDetails>(DETAIL_TTL, CACHE_SIZE)

    override fun search(query: String, size: Int, autocomplete: Boolean): PlaceSearch =
        searches.get("${if (autocomplete) "a" else "s"}|$size|$query") {
            var jusoFailed = false
            if (properties.jusoSearch != null) {
                try {
                    val found = juso.search(query, size).items
                    if (found.isNotEmpty()) return@get PlaceSearch(withCoordinates(found), PlaceSource.JUSO)
                } catch (e: JusoFailedException) {
                    log.warn(
                        "Juso search failed{}: {}",
                        if (autocomplete) "" else ", falling back to Nominatim",
                        e.message,
                    )
                    jusoFailed = true
                }
            }
            // 자동완성은 Nominatim으로 넘어가지 않는다(빈 결과. 사람이 Enter로 검색하면 그때 넘어간다)
            if (autocomplete) return@get PlaceSearch(emptyList(), PlaceSource.JUSO)
            searchFallback(query, size, jusoFailed)
        }

    private fun searchFallback(query: String, size: Int, jusoFailed: Boolean): PlaceSearch {
        if (!properties.nominatimEnabled) {
            if (jusoFailed) throw searchFailed()
            return PlaceSearch(emptyList(), PlaceSource.JUSO)
        }
        return try {
            PlaceSearch(nominatim.search(query, size).map { candidateOf(it, it.lat, it.lng) }, PlaceSource.OSM)
        } catch (e: NominatimFailedException) {
            log.warn("Nominatim search failed: {}", e.message)
            throw searchFailed()
        }
    }

    override fun features() = PlaceFeatures(autocomplete = properties.jusoSearch != null, details = detailsAvailable())

    // 상세주소: 동 목록 → (동이 하나 이하면 바로) 층 · 호. 건물의 상세주소는 자주 바뀌지 않아 1시간 담아 둔다
    override fun details(buildingId: BuildingId, dong: String?): PlaceDetails =
        detailCache.get("$buildingId|${dong.orEmpty()}") {
            if (!detailsAvailable()) return@get PlaceDetails(emptyList(), emptyList())
            try {
                if (dong != null) return@get unitsOf(buildingId, dong)
                val dongs = jusoDetails(buildingId, null).mapNotNull { it.dong }.distinct()
                // 동이 둘 이상이면 동부터 고르게 하고, 하나 이하면 바로 층 · 호까지
                val single = dongs.singleOrNull().orEmpty()
                if (dongs.size > 1) {
                    PlaceDetails(dongs.map { PlaceDong(it, unitPart(it, "동") ?: it) }, emptyList())
                } else {
                    unitsOf(buildingId, single)
                }
            } catch (e: JusoFailedException) {
                log.warn("Juso details failed: {}", e.message)
                throw UpstreamFailedException("지금은 상세주소를 찾을 수 없습니다", "Place details failed", e)
            }
        }

    private fun unitsOf(buildingId: BuildingId, dong: String): PlaceDetails {
        val units = jusoDetails(buildingId, dong)
            .map { unit ->
                val dongLabel = unitPart(unit.dong ?: dong.ifEmpty { null }, "동")
                val floor = floorOf(unit.floor)
                val ho = unitPart(unit.ho, "호")
                PlaceUnit(dongLabel, floor, ho, listOfNotNull(dongLabel, floor, ho).joinToString(" "))
            }
            .filter { it.label.isNotEmpty() }
            .distinctBy { it.label }
        return PlaceDetails(emptyList(), units.take(MAX_UNITS), truncated = units.size > MAX_UNITS)
    }

    private fun jusoDetails(id: BuildingId, dong: String?) =
        juso.details(id.admCd, id.rnMgtSn, id.udrtYn, id.buldMnnm, id.buldSlno, dong)

    private fun detailsAvailable() = properties.jusoSearch != null && properties.jusoDetail != null

    override fun reverse(lat: Double, lng: Double): PlaceCandidate? {
        if (!properties.nominatimEnabled) return null
        return try {
            nominatim.reverse(lat, lng)?.let { candidateOf(it, lat, lng) }
        } catch (e: NominatimFailedException) {
            log.warn("Nominatim reverse failed: {}", e.message)
            throw UpstreamFailedException("지금은 위치의 주소를 찾을 수 없습니다", "Place reverse failed", e)
        }
    }

    // 정규화: 도로명주소(검색 + 좌표) → Nominatim. 제공자가 실패해도 예외 없이 null(저장을 막지 않는다)
    override fun geocode(address: String): GeocodedPlace? = geocodes.get(address.trim()) {
        val queries = listOfNotNull(address.trim(), buildingAddress(address)).distinct()
        queries.firstNotNullOfOrNull(::geocodeByJuso)
            ?: queries.firstNotNullOfOrNull { geocodeByNominatim(it, address) }
    }

    private fun geocodeByJuso(address: String): GeocodedPlace? {
        if (properties.jusoSearch == null || properties.jusoCoord == null) return null
        return try {
            val result = juso.search(address, GEOCODE_CANDIDATES)
            val match = result.items.singleOrNull()?.takeIf { result.totalCount == 1 }
                ?: result.items.firstOrNull {
                    compact(it.road) == compact(address) ||
                        compact(it.jibun) == compact(address)
                }
            match?.let(juso::coordinates)?.let { (lat, lng) ->
                GeocodedPlace(
                    lat,
                    lng,
                    Regions.codeOfPlace(match.road, null, null),
                    Regions.of(match.road)?.label,
                    PlaceSource.JUSO,
                    Regions.regionOfPlace(match.road, match.jibun, null)?.city,
                )
            }
        } catch (e: JusoFailedException) {
            log.warn("Juso geocode failed: {}", e.message)
            null
        }
    }

    private fun geocodeByNominatim(query: String, original: String): GeocodedPlace? {
        if (!properties.nominatimEnabled) return null
        return try {
            val wanted = Regions.codeOfPlace(original, null, null)
            nominatim.search(query, 1).firstOrNull()
                ?.takeIf { it.rank >= MIN_NOMINATIM_RANK }
                ?.takeIf { wanted == null || Regions.codeOfPlace(it.address, null, null) == wanted }
                ?.let {
                    GeocodedPlace(
                        it.lat,
                        it.lng,
                        Regions.codeOfPlace(it.address, null, null),
                        Regions.of(it.address)?.label,
                        PlaceSource.OSM,
                        Regions.regionOfPlace(it.address, null, null)?.city,
                    )
                }
        } catch (e: NominatimFailedException) {
            log.warn("Nominatim geocode failed: {}", e.message)
            null
        }
    }

    // 검색 결과마다 좌표제공 API를 함께 부른다(가상 스레드). 못 받은 결과는 좌표 없이 둔다
    private fun withCoordinates(addresses: List<JusoAddress>): List<PlaceCandidate> {
        if (properties.jusoCoord == null) return addresses.map { candidateOf(it, null) }
        return Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            val futures = addresses.map { address ->
                executor.submit<Pair<Double, Double>?> { juso.coordinates(address) }
            }
            addresses.zip(futures).map { (address, future) ->
                val point = try {
                    future.get(COORDINATE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
                } catch (e: ExecutionException) {
                    log.warn("Juso coordinates failed: {}", e.cause?.message)
                    null
                } catch (e: TimeoutException) {
                    log.warn("Juso coordinates timed out: {}", e.message)
                    future.cancel(true)
                    null
                }
                candidateOf(address, point)
            }
        }
    }

    private fun candidateOf(address: JusoAddress, point: Pair<Double, Double>?) = PlaceCandidate(
        name = address.building,
        address = address.road,
        jibunAddress = address.jibun,
        short = Regions.of(address.road, address.jibun)?.label,
        regionCode = Regions.codeOfPlace(address.road, null, null) ?: Regions.codeOfPlace(address.jibun, null, null),
        lat = point?.first,
        lng = point?.second,
        buildingId = if (detailsAvailable()) {
            with(address) { BuildingId.of(admCd, rnMgtSn, udrtYn, buldMnnm, buldSlno) }
        } else {
            null
        },
    )

    private fun candidateOf(place: NominatimPlace, lat: Double, lng: Double) = PlaceCandidate(
        name = place.name,
        address = place.address,
        jibunAddress = null,
        short = Regions.of(place.address)?.label,
        regionCode = Regions.codeOfPlace(place.address, null, null),
        lat = lat,
        lng = lng,
    )

    private fun searchFailed() = UpstreamFailedException("지금은 장소를 검색할 수 없습니다", "Place search failed")

    private companion object {
        val SEARCH_TTL: Duration = Duration.ofMinutes(10)
        val GEOCODE_TTL: Duration = Duration.ofHours(1)
        val COORDINATE_TIMEOUT: Duration = Duration.ofSeconds(5)
        val DETAIL_TTL: Duration = Duration.ofHours(1)
        const val MAX_UNITS = 2_000 // 큰 단지의 층 · 호. 넘으면 앞쪽만(truncated)
        const val CACHE_SIZE = 1_000
        const val GEOCODE_CANDIDATES = 5
        const val MIN_NOMINATIM_RANK = 28 // 건물 · 번지 · 장소(30). 길(26 · 27) · 동네는 버린다
        val SPACES = Regex("\\s+")

        // "판교역로 166 3층 301호" → "판교역로 166": 도로명 + 건물번호까지만(뒤의 층 · 호 · 괄호 메모를 떼어 다시 찾는다)
        val BUILDING_ADDRESS = Regex("^(.*?\\S(?:로|길)\\s*\\d+(?:-\\d+)?)(?=$|[\\s,(]).*$")

        fun compact(text: String?) = text?.replace(SPACES, "").orEmpty()

        // 상세주소 API의 값 꼴은 안내에 없다. 숫자만 오면("101", "302") 단위를 붙이고 글자가 있으면 그대로 둔다
        fun unitPart(value: String?, unit: String): String? {
            val text = value?.trim()?.ifEmpty { null } ?: return null
            return if (text.all(Char::isDigit) || UNIT_NUMBER.matches(text)) "$text$unit" else text
        }

        // 층: "3" → "3층", "B1" · "-1" → "지하 1층", "지하1" → "지하 1층", "3층" · "옥탑"은 그대로
        fun floorOf(value: String?): String? {
            val text = value?.trim()?.ifEmpty { null } ?: return null
            BASEMENT.matchEntire(text)?.let { return "지하 ${it.groupValues[1]}층" }
            return unitPart(text, "층")
        }

        val UNIT_NUMBER = Regex("^\\d+(?:-\\d+)?$")
        val BASEMENT = Regex("^(?:B|b|-|지하\\s*)(\\d+)층?$")

        fun buildingAddress(address: String) = BUILDING_ADDRESS.matchEntire(address.trim())?.groupValues?.get(1)
    }
}
