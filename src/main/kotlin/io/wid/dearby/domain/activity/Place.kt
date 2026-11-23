package io.wid.dearby.domain.activity

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.region.Regions

// 활동이 열리는 장소(시안 ④의 장소 카드와 행의 장소 줄). 구분 항목의 덮어쓰기(#96)가 장소를 한 덩어리로 바꾸므로 한 타입으로 묶는다.
// short는 목록 행에 쓰는 짧은 꼴("서울 관악구", "온라인", 시안의 placeShort), lat·lng는 지도에 쓰는 좌표(WGS84)다.
// 지오코딩이 붙기 전에는(뒤 이슈) 짧은 꼴과 좌표를 관리자가 넣는다. 칸은 모두 선택이지만 하나는 있어야 하고 좌표는 둘이 함께 있다.
// regionCode는 지역 API의 시 · 도 코드(#106)이고 요청으로 받지 않는다. 기본값은 글 칸에서 읽은 값이고(Regions.codeOfPlace)
// 지오코딩이 찾으면 그 값이다(ActivityService). 활동 · 구분 항목의 장소는 저장한 값으로 읽고 일정의 장소는 읽을 때 계산한다.
// 표를 고치면 저장한 행이 옛 값이므로 검증하지 않는다.
// regionCity는 그 시 · 도 안의 시 · 군 · 구 이름(지역 색인, "관악구" · "청주시", 세종 · 모르면 null)이고 regionCode와 같은 곳에서 정한다
// (Regions.regionOfPlace, 지오코딩이 찾으면 그 값). 지역 거르기 값은 "regionCode regionCity"("서울 관악구")다(docs/api/region-field.md)
data class Place(
    val name: String?,
    val address: String?,
    val short: String?,
    val lat: Double?,
    val lng: Double?,
    val regionCode: String? = Regions.codeOfPlace(address, short, name),
    val regionCity: String? = Regions.regionOfPlace(address, short, name)?.city,
) {
    init {
        requireValid(name == null || isOneLine(name, NAME_MAX_LENGTH), "place.name")
        requireValid(address == null || isOneLine(address, ADDRESS_MAX_LENGTH), "place.address")
        requireValid(short == null || isOneLine(short, SHORT_MAX_LENGTH), "place.short")
        requireValid((lat == null) == (lng == null), "place.lat, place.lng")
        requireValid(lat == null || lat in -MAX_LAT..MAX_LAT, "place.lat")
        requireValid(lng == null || lng in -MAX_LNG..MAX_LNG, "place.lng")
        requireValid(name != null || address != null || short != null || lat != null, "place")
    }

    companion object {
        // 요청 DTO의 형식 검사도 이 값을 쓴다(인가보다 먼저 400)
        const val NAME_MAX_LENGTH = 100 // activities.place_name
        const val ADDRESS_MAX_LENGTH = 200 // activities.place_address
        const val SHORT_MAX_LENGTH = 30 // activities.place_short
        const val MAX_LAT = 90.0
        const val MAX_LNG = 180.0

        // 글 칸을 정리한 장소(NFC, 앞뒤 공백. 비면 없는 칸). 남은 칸이 하나도 없으면 장소가 없는 것(null)이다
        fun create(name: String?, address: String?, short: String?, lat: Double?, lng: Double?): Place? {
            val texts = listOf(name, address, short).map { it?.let(::cleaned)?.ifEmpty { null } }
            if (texts.all { it == null } && lat == null && lng == null) return null
            return Place(texts[0], texts[1], texts[2], lat, lng)
        }
    }
}
