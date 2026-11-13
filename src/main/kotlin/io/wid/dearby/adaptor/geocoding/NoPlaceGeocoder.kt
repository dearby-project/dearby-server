package io.wid.dearby.adaptor.geocoding

import io.wid.dearby.application.activity.required.GeocodedPlace
import io.wid.dearby.application.activity.required.PlaceGeocoder
import org.springframework.stereotype.Component

// 지오코딩 서비스와 키가 정해지기 전(막힘 #235)의 구현: 늘 못 찾는다. 서비스가 정해지면 그 API를 부르는 구현으로 바꾼다
@Component
class NoPlaceGeocoder : PlaceGeocoder {
    override fun geocode(address: String): GeocodedPlace? = null
}
