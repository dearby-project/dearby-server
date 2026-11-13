package io.wid.dearby.application.activity.required

// 장소 지오코딩(#106): 주소로 좌표와 시 · 도 코드를 찾는다. 어느 서비스와 키를 쓸지 정하지 않아(Q27, 막힘 #235) 지금 구현
// (adaptor/geocoding/NoPlaceGeocoder)은 늘 못 찾는다. 못 찾으면 장소의 글 칸에서 읽은 시 · 도를 쓴다(Place.regionCode).
// 바깥 API를 부르는 구현을 붙일 때는 ActivityService가 트랜잭션과 활동 행 잠금 밖에서 부르게 나눈다(ProgramService의 업로드 붙이기처럼)
fun interface PlaceGeocoder {
    // 찾은 좌표와 시 · 도 코드. 못 찾으면 null
    fun geocode(address: String): GeocodedPlace?
}

// 좌표는 WGS84, regionCode는 Regions.CODES 가운데 하나이고 모르면 null이다
data class GeocodedPlace(val lat: Double, val lng: Double, val regionCode: String?)
