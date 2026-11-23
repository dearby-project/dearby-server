package io.wid.dearby.application.place

import io.wid.dearby.application.place.required.PlaceGeocoder
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.organization.Coordinates
import io.wid.dearby.domain.region.Regions
import org.springframework.stereotype.Component

// 저장할 때의 장소 정규화(docs/api/place.md "정규화", D-48): 글자 주소만 있는 장소에 좌표 · 짧은 꼴 · 시 · 도를 채운다.
// 사람이 고른(보낸) 값이 먼저라 빈 칸만 채우고, 채울 칸이 없으면 바깥 API를 부르지 않는다(검색해서 고른 장소는 대개 다 차 있다).
// 바깥 API를 부르므로 부르는 쪽은 트랜잭션 · 행 잠금 밖에서 부른다
@Component
class PlaceLocator(private val placeGeocoder: PlaceGeocoder) {

    /**
     * 빈 좌표 · 빈 짧은 꼴(withShort일 때) · 모르는 시 · 도를 주소로 찾아 채운 장소. 주소가 없거나 못 찾으면 그대로다.
     * withShort는 짧은 꼴 칸이 있는 장소인지(시간표 항목에는 없다), withRegion은 시 · 도 · 시 · 군 · 구를 저장하는 장소인지다(활동 · 구분 항목 ·
     * 일정, 지역 색인 V88. 회차 예외 · 시간표 항목은 저장하지 않는다). 저장하지 않는 칸 때문에 바깥 API를 부르지 않는다
     */
    fun locate(place: Place?, withShort: Boolean = true, withRegion: Boolean = true): Place? {
        val address = place?.address ?: return place
        // 짧은 꼴은 주소 글자에서 먼저 읽는다("서울특별시 관악구 …" → "서울 관악구"). 읽으면 바깥 API를 부르지 않아도 된다
        val read = if (withShort && place.short == null) place.copy(short = Regions.of(address)?.label) else place
        if (!missing(read, withShort, withRegion)) return read
        val found = placeGeocoder.geocode(address) ?: return read
        val regionCode = read.regionCode ?: found.regionCode
        return read.copy(
            lat = read.lat ?: found.lat,
            lng = if (read.lat == null) found.lng else read.lng,
            short = read.short ?: found.short?.take(Place.SHORT_MAX_LENGTH)?.takeIf { withShort },
            regionCode = regionCode,
            // 시 · 군 · 구는 시 · 도가 같을 때만 찾은 값으로 채운다(글자에서 읽은 시 · 도와 다른 곳의 시 · 군 · 구를 섞지 않는다)
            regionCity = read.regionCity ?: found.regionCity?.takeIf { found.regionCode == regionCode },
        )
    }

    // 채울 칸이 남았는지: 좌표, 짧은 꼴(칸이 있으면), 시 · 도와 시 · 군 · 구(저장하면. 세종은 시 · 군 · 구가 없다)
    private fun missing(place: Place, withShort: Boolean, withRegion: Boolean) =
        place.lat == null || (withShort && place.short == null) || (withRegion && !regionKnown(place))

    private fun regionKnown(place: Place) =
        place.regionCode != null && (place.regionCity != null || !Regions.hasCities(place.regionCode))

    // 조직 주소(도로명, 없으면 지번)의 좌표. 못 찾으면 null
    fun coordinatesOf(road: String?, lot: String?): Coordinates? {
        val address = road ?: lot ?: return null
        val found = placeGeocoder.geocode(address) ?: lot?.takeIf { road != null }?.let(placeGeocoder::geocode)
        return found?.let { Coordinates(it.lat, it.lng) }
    }
}
