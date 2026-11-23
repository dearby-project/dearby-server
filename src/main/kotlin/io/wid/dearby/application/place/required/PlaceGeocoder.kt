package io.wid.dearby.application.place.required

// 장소 정규화(docs/api/place.md "정규화", D-48): 글자 주소로 저장할 좌표와 시 · 도 코드 · 짧은 꼴을 찾는다. 확실할 때만 찾은 것으로 친다.
// 구현(adaptor/geocoding/PublicPlaceService)은 도로명주소 검색 + 좌표제공 API를 먼저, 키가 없거나 못 찾으면 Nominatim을 쓴다.
// 바깥 API를 부르므로 부르는 쪽은 트랜잭션과 행 잠금 밖에서 부른다(PlaceLocator를 거쳐서)
fun interface PlaceGeocoder {
    // 찾은 좌표와 시 · 도 코드 · 짧은 꼴. 못 찾거나 제공자가 실패하면 null(저장은 막지 않는다)
    fun geocode(address: String): GeocodedPlace?
}

// 좌표는 WGS84, regionCode는 Regions.CODES 가운데 하나이고 모르면 null, short는 "시도 약칭 + 시군구"(Regions.of의 label)이고 모르면 null.
// regionCity는 찾은 주소의 시 · 군 · 구(지역 색인, Regions.regionOfPlace. 일반구는 붙이지 않는다)이고 모르면 null.
// source는 좌표를 준 곳이다(OSM이면 ODbL 출처 표시 대상)
data class GeocodedPlace(
    val lat: Double,
    val lng: Double,
    val regionCode: String?,
    val short: String? = null,
    val source: PlaceSource = PlaceSource.JUSO,
    val regionCity: String? = null,
)

// 검색 · 좌표를 준 제공자. JUSO는 행정안전부 도로명주소(검색 · 좌표제공), OSM은 OpenStreetMap Nominatim
enum class PlaceSource { JUSO, OSM }
