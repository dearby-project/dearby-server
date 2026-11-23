package io.wid.dearby.application.place.required

import io.wid.dearby.domain.UpstreamFailedException

// 장소 검색(docs/api/place.md, D-48): 호스트 · 운영자가 장소를 적을 때 검색어로 고를 후보와, 지도에서 찍은 점의 주소.
// 구현은 adaptor/geocoding/PublicPlaceService(도로명주소 API → Nominatim). 키는 서버 설정에만 있고 클라이언트는 이 결과 모양만 본다
interface PlaceDirectory {
    /**
     * 검색어(도로명 · 지번 · 건물명 · 장소 이름)로 찾은 후보를 size개까지.
     * @throws UpstreamFailedException 모든 제공자가 실패했을 때(결과가 없는 것과 다르다)
     */
    @Throws(UpstreamFailedException::class)
    fun search(query: String, size: Int): PlaceSearch

    /**
     * 좌표의 주소(역지오코딩). 바다 · 외국처럼 주소가 없으면 null.
     * @throws UpstreamFailedException 제공자가 실패했을 때
     */
    @Throws(UpstreamFailedException::class)
    fun reverse(lat: Double, lng: Double): PlaceCandidate?
}

data class PlaceSearch(val items: List<PlaceCandidate>, val source: PlaceSource)

// 후보 하나. address는 도로명주소(OSM은 시도부터 쓰는 한국식 순서로 맞춘 주소), jibunAddress는 지번 주소(모르면 null).
// 좌표는 WGS84이고 못 찾았으면 둘 다 null이다(화면이 지도에서 찍게 한다). short · regionCode는 주소로 계산한다(Regions)
data class PlaceCandidate(
    val name: String?,
    val address: String,
    val jibunAddress: String?,
    val short: String?,
    val regionCode: String?,
    val lat: Double?,
    val lng: Double?,
)
