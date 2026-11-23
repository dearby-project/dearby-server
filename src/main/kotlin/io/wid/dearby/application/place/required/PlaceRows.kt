package io.wid.dearby.application.place.required

// 기존 장소 채우기(docs/api/place.md "기존 장소 채우기")가 읽고 쓰는 장소 행. 도메인 객체를 만들지 않고 저장 칸 그대로 다룬다
// (옛 행이 지금 검증에 맞지 않아도 멈추지 않게, ActivityPlaceRegionFill과 같은 까닭)
interface PlaceRows {
    // 주소가 있고 좌표 · 짧은 꼴 · 시 · 도 · 시 · 군 · 구(세종은 빼고) 가운데 그 표에 있는 칸이 하나라도 빈 행
    fun findUnlocated(table: PlaceTable): List<UnlocatedPlace>

    // 빈 칸만 채운다(그 사이 사람이 넣은 값은 그대로). 바뀐 행이 있으면 true
    fun fill(table: PlaceTable, key: String, fill: PlaceFill): Boolean
}

// 장소를 저장하는 표. hasShort · hasRegion은 짧은 꼴 · 시 · 도 코드와 시 · 군 · 구 칸이 있는지다(일정은 지역 색인 V88부터)
enum class PlaceTable(val hasShort: Boolean, val hasRegion: Boolean) {
    ACTIVITIES(hasShort = true, hasRegion = true),
    ACTIVITY_TRACKS(hasShort = true, hasRegion = true),
    ACTIVITY_SCHEDULES(hasShort = true, hasRegion = true),
    SCHEDULE_EXCEPTIONS(hasShort = true, hasRegion = false),
    TIMETABLE_ITEMS(hasShort = false, hasRegion = false),
    ORGANIZATIONS(hasShort = false, hasRegion = false),
}

// key는 그 표에서 행을 가리키는 값이다(저장소가 정한다. 회차 예외는 일정 id와 날짜)
data class UnlocatedPlace(
    val key: String,
    val address: String,
    val lat: Double?,
    val short: String?,
    val regionCode: String?,
    val regionCity: String? = null,
)

// 채울 값. null인 칸은 건드리지 않는다
data class PlaceFill(
    val lat: Double?,
    val lng: Double?,
    val short: String?,
    val regionCode: String?,
    val regionCity: String? = null,
)
