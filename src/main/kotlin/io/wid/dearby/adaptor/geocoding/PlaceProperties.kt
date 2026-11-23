package io.wid.dearby.adaptor.geocoding

import org.springframework.boot.context.properties.ConfigurationProperties

// 장소 검색 · 정규화 설정(application.yaml dearby.place, docs/api/place.md "설정"). 키가 비면 그 제공자를 건너뛰고 Nominatim으로 대신한다.
// 키는 저장소 · 로그 · 응답에 넣지 않는다
@ConfigurationProperties("dearby.place")
data class PlaceProperties(
    val jusoSearchKey: String? = null, // 도로명주소 검색 API 승인키(JUSO_SEARCH_KEY)
    val jusoCoordKey: String? = null, // 도로명주소 좌표제공 API 승인키(JUSO_COORD_KEY). 없으면 도로명주소 검색 결과에 좌표가 없다
    val jusoDetailKey: String? = null, // 도로명주소 상세주소 API 승인키(JUSO_DETAIL_KEY). 없으면 상세주소는 직접 적는 칸만
    val jusoBaseUrl: String = "https://business.juso.go.kr",
    val nominatimEnabled: Boolean = true, // OSM Nominatim으로 대신할지(NOMINATIM_ENABLED)
    val nominatimBaseUrl: String = "https://nominatim.openstreetmap.org",
    // Nominatim 이용 정책: 앱을 알아볼 수 있는 User-Agent(라이브러리 기본값은 막힌다). 연락처를 넣으려면 NOMINATIM_USER_AGENT로 바꾼다
    val nominatimUserAgent: String = "Dearby-Server/1.0 (+https://github.com/fixabley/dearby-server)",
) {
    val jusoSearch: String? get() = jusoSearchKey?.trim()?.ifEmpty { null }
    val jusoCoord: String? get() = jusoCoordKey?.trim()?.ifEmpty { null }
    val jusoDetail: String? get() = jusoDetailKey?.trim()?.ifEmpty { null }
}
