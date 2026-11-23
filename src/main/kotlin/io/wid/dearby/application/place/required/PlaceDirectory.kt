package io.wid.dearby.application.place.required

import io.wid.dearby.domain.UpstreamFailedException

// 장소 검색(docs/api/place.md, D-48): 호스트 · 운영자가 장소를 적을 때 검색어로 고를 후보와, 지도에서 찍은 점의 주소,
// 고른 건물의 상세주소(동 · 층 · 호) 후보.
// 구현은 adaptor/geocoding/PublicPlaceService(도로명주소 API → Nominatim). 키는 서버 설정에만 있고 클라이언트는 이 결과 모양만 본다
interface PlaceDirectory {
    /**
     * 검색어(도로명 · 지번 · 건물명 · 장소 이름)로 찾은 후보를 size개까지.
     * autocomplete면 자동완성(입력이 멈출 때마다)이라 도로명주소 검색만 부르고 Nominatim으로 넘어가지 않는다(초당 1회 이용 정책).
     * 도로명주소가 실패하거나 키가 없으면 빈 결과다.
     * @throws UpstreamFailedException 모든 제공자가 실패했을 때(결과가 없는 것과 다르다). 자동완성은 던지지 않는다
     */
    @Throws(UpstreamFailedException::class)
    fun search(query: String, size: Int, autocomplete: Boolean = false): PlaceSearch

    /**
     * 좌표의 주소(역지오코딩). 바다 · 외국처럼 주소가 없으면 null.
     * @throws UpstreamFailedException 제공자가 실패했을 때
     */
    @Throws(UpstreamFailedException::class)
    fun reverse(lat: Double, lng: Double): PlaceCandidate?

    /**
     * 검색 결과의 건물(buildingId)의 상세주소 후보. dong이 없으면 동 목록을 주고, 동이 하나뿐이거나 없으면 층 · 호까지 준다.
     * dong이 있으면 그 동의 층 · 호. 상세주소를 쓸 수 없으면(키 없음) 빈 결과다.
     * @throws UpstreamFailedException 제공자가 실패했을 때
     */
    @Throws(UpstreamFailedException::class)
    fun details(buildingId: BuildingId, dong: String?): PlaceDetails

    // 이 서버에서 쓸 수 있는 것: 자동완성(도로명주소 검색 키), 상세주소(검색 키와 상세주소 키 모두)
    fun features(): PlaceFeatures
}

data class PlaceSearch(val items: List<PlaceCandidate>, val source: PlaceSource)

// 후보 하나. address는 도로명주소(OSM은 시도부터 쓰는 한국식 순서로 맞춘 주소), jibunAddress는 지번 주소(모르면 null).
// 좌표는 WGS84이고 못 찾았으면 둘 다 null이다(화면이 지도에서 찍게 한다). short · regionCode는 주소로 계산한다(Regions).
// buildingId는 상세주소를 물을 건물 번호이고, 도로명주소 결과이면서 상세주소를 쓸 수 있을 때만 있다
data class PlaceCandidate(
    val name: String?,
    val address: String,
    val jibunAddress: String?,
    val short: String?,
    val regionCode: String?,
    val lat: Double?,
    val lng: Double?,
    val buildingId: BuildingId? = null,
)

// 도로명주소의 건물 하나를 가리키는 번호: 행정구역코드(10자리) · 도로명코드(12자리) · 지하여부(0 · 1) · 건물본번 · 건물부번을 '-'로 이은 것.
// 상세주소 API(addrDetailApi)가 받는 칸 그대로다. 클라이언트에는 뜻 없는 글자로 보이고 그대로 되돌려 받는다
@JvmInline
value class BuildingId private constructor(val value: String) {
    val admCd: String get() = parts[0]
    val rnMgtSn: String get() = parts[1]
    val udrtYn: String get() = parts[2]
    val buldMnnm: String get() = parts[3]
    val buldSlno: String get() = parts[4]
    private val parts: List<String> get() = value.split('-')

    override fun toString() = value

    companion object {
        private val FORMAT = Regex("^\\d{10}-\\d{12}-[01]-\\d{1,5}-\\d{1,5}$")

        // 형식이 맞지 않으면 null
        fun parse(value: String): BuildingId? = value.trim().takeIf(FORMAT::matches)?.let(::BuildingId)

        fun of(admCd: String, rnMgtSn: String, udrtYn: String, buldMnnm: String, buldSlno: String): BuildingId? =
            parse(listOf(admCd, rnMgtSn, udrtYn, buldMnnm, buldSlno).joinToString("-"))
    }
}

// 상세주소 후보. dongs는 건물의 동(둘 이상일 때만, 아니면 빈 목록), units는 층 · 호(동을 골라야 하면 빈 목록).
// truncated면 units가 많아 앞쪽만 담았다(화면은 직접 적게 한다)
data class PlaceDetails(val dongs: List<PlaceDong>, val units: List<PlaceUnit>, val truncated: Boolean = false)

// 동 하나. name은 상세주소 API의 값 그대로(다시 물을 때 dong으로 보낸다), label은 보일 꼴("101" → "101동")
data class PlaceDong(val name: String, val label: String)

// 상세주소 하나. label은 동 · 층 · 호를 이은 꼴("101동 3층 302호")로 장소 이름 뒤에 붙인다
data class PlaceUnit(val dong: String?, val floor: String?, val ho: String?, val label: String)

data class PlaceFeatures(val autocomplete: Boolean, val details: Boolean)
