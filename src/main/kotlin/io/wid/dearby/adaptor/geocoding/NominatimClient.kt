package io.wid.dearby.adaptor.geocoding

import org.springframework.http.HttpHeaders
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.util.UriBuilder
import tools.jackson.databind.JsonNode

// OpenStreetMap Nominatim(도로명주소 키가 없거나 실패할 때). 이용 정책(https://operations.osmfoundation.org/policies/nominatim/)에 따라
// 앱을 알아볼 수 있는 User-Agent를 보내고 서버 전체에서 초당 1회로 줄 세운다. 결과는 ODbL이라 저장해 쓸 수 있고 출처(© OpenStreetMap 기여자)를 밝힌다.
// 한국 주소는 display_name이 거꾸로("166, 판교역로, …, 경기도")라 address 칸으로 시도부터 쓰는 순서를 다시 만든다
internal class NominatimClient(builder: RestClient.Builder, private val properties: PlaceProperties) {

    private val http = builder.defaultHeader(HttpHeaders.USER_AGENT, properties.nominatimUserAgent).build()
    private val lock = Any()
    private var lastRequestAt = 0L

    fun search(query: String, limit: Int): List<NominatimPlace> {
        val body = get("/search") {
            it.queryParam("q", query)
                .queryParam("format", "jsonv2")
                .queryParam("addressdetails", 1)
                .queryParam("countrycodes", "kr")
                .queryParam("accept-language", "ko")
                .queryParam("limit", limit + EXTRA_RESULTS)
        }
        // 한 길이 여러 조각(way)으로 나뉘어 같은 이름 · 주소가 겹쳐 온다. 첫 것만 남긴다
        return body?.toList().orEmpty().mapNotNull(::placeOf).distinctBy { it.name to it.address }.take(limit)
    }

    fun reverse(lat: Double, lng: Double): NominatimPlace? {
        val body = get("/reverse") {
            it.queryParam("lat", lat)
                .queryParam("lon", lng)
                .queryParam("format", "jsonv2")
                .queryParam("addressdetails", 1)
                .queryParam("accept-language", "ko")
                .queryParam("zoom", BUILDING_ZOOM)
        } ?: return null
        if (body.has("error")) return null
        return placeOf(body)
    }

    private fun get(path: String, params: (UriBuilder) -> UriBuilder): JsonNode? {
        throttle()
        return try {
            http.get().uri(properties.nominatimBaseUrl + path) {
                params(it).build()
            }.retrieve().body(JsonNode::class.java)
        } catch (e: RestClientException) {
            throw NominatimFailedException("request failed: ${e.javaClass.simpleName}", e)
        }
    }

    private fun placeOf(node: JsonNode): NominatimPlace? {
        val lat = node.path("lat").asString("").toDoubleOrNull() ?: return null
        val lng = node.path("lon").asString("").toDoubleOrNull() ?: return null
        val address = node.path("address")
        if (address.path("country_code").asString("") != KOREA) return null
        val parts = ADDRESS_KEYS.mapNotNull { keys ->
            keys.firstNotNullOfOrNull { address.path(it).asString("").trim().ifEmpty { null } }
        }
        val korean = parts.distinct().joinToString(" ").ifEmpty { return null }
        val name = node.path("name").asString("").trim().ifEmpty { null }
            ?.takeIf {
                node.path("category").asString("") !in UNNAMED_CATEGORIES &&
                    it != address.path("road").asString("")
            }
        return NominatimPlace(name, korean, lat, lng, node.path("place_rank").asInt(0))
    }

    // 직전 요청에서 1초가 지나지 않았으면 기다린다(서버 전체에서 한 줄)
    private fun throttle() = synchronized(lock) {
        val wait = lastRequestAt + MIN_INTERVAL_MS - System.currentTimeMillis()
        if (wait > 0) Thread.sleep(wait)
        lastRequestAt = System.currentTimeMillis()
    }

    private companion object {
        const val KOREA = "kr"
        const val MIN_INTERVAL_MS = 1_000L
        const val BUILDING_ZOOM = 18
        const val EXTRA_RESULTS = 5 // 겹친 결과를 지운 뒤에도 limit개가 남게 더 받는다

        // 시도 · 시 · 군 · 구 · 도로 · 건물번호 차례(같은 칸이 여러 이름으로 올 수 있어 앞의 것부터). 동 이름은 도로명주소에 쓰지 않는다
        val ADDRESS_KEYS = listOf(
            listOf("province", "state"),
            listOf("city"),
            listOf("county"),
            listOf("borough", "city_district"),
            listOf("road"),
            listOf("house_number"),
        )

        // 이름이 장소 이름이 아닌 종류(길 · 행정구역)
        val UNNAMED_CATEGORIES = setOf("highway", "boundary", "place")
    }
}

// address는 시도부터 쓰는 주소, rank는 Nominatim place_rank(26 길, 30 건물 · 장소)
internal data class NominatimPlace(
    val name: String?,
    val address: String,
    val lat: Double,
    val lng: Double,
    val rank: Int,
)

internal class NominatimFailedException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
