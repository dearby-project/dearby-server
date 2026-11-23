package io.wid.dearby.adaptor.web.v1.places

import io.wid.dearby.application.place.PlaceNormalizationService
import io.wid.dearby.application.place.PlaceNormalizationView
import io.wid.dearby.application.place.PlaceSearchService
import io.wid.dearby.application.place.required.PlaceCandidate
import io.wid.dearby.application.place.required.PlaceDetails
import io.wid.dearby.application.place.required.PlaceDong
import io.wid.dearby.application.place.required.PlaceFeatures
import io.wid.dearby.application.place.required.PlaceSearch
import io.wid.dearby.application.place.required.PlaceUnit
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

// 장소 검색과 기존 장소 채우기(docs/api/place.md, D-48). 검색 · 역지오코딩은 로그인한 사용자(프로그램을 여는 호스트 · 운영자),
// 채우기는 운영자만이다. 바깥 제공자의 키는 서버에만 있고 응답에 싣지 않는다
@RestController
@RequestMapping("/v1/places")
class PlaceController(
    private val placeSearchService: PlaceSearchService,
    private val placeNormalizationService: PlaceNormalizationService,
) {

    // 검색어(2~80자)로 찾은 후보. size는 1~10(기본 7). autocomplete면 자동완성(도로명주소만, Nominatim으로 넘어가지 않음).
    // 400 · 429 PLACE_SEARCH_RATE_LIMITED · 502
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @GetMapping("/search")
    fun search(
        @RequestParam("q") query: String,
        @RequestParam("size", defaultValue = "7") size: Int,
        @RequestParam("autocomplete", defaultValue = "false") autocomplete: Boolean,
        user: User,
    ) = PlaceSearchResponse.from(placeSearchService.search(user.id, query, size, autocomplete))

    // 이 서버에서 자동완성 · 상세주소를 쓸 수 있는지. 화면이 처음 한 번 부른다(요청 수에 세지 않는다)
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @GetMapping("/features")
    fun features(): PlaceFeatures = placeSearchService.features()

    // 검색 결과 건물(buildingId)의 상세주소 후보. dong이 없으면 동 목록(동이 하나 이하면 층 · 호까지), 있으면 그 동의 층 · 호.
    // 400 · 429 PLACE_SEARCH_RATE_LIMITED · 502
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @GetMapping("/details")
    fun details(
        @RequestParam("buildingId") buildingId: String,
        @RequestParam("dong", required = false) dong: String?,
        user: User,
    ) = PlaceDetailsResponse.from(placeSearchService.details(user.id, buildingId, dong))

    // 지도에서 찍은 점의 주소. 주소가 없는 곳이면 item이 null
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @GetMapping("/reverse")
    fun reverse(@RequestParam("lat") lat: Double, @RequestParam("lng") lng: Double, user: User) =
        PlaceReverseResponse(placeSearchService.reverse(user.id, lat, lng)?.let(PlaceCandidateResponse::from))

    // 기존 장소 채우기를 뒤에서 시작한다(202). dryRun이면 찾기만 한다. 돌고 있으면 409 PLACE_NORMALIZATION_RUNNING
    @RolesAllowed(UserRole.Name.ADMIN)
    @PostMapping("/normalization")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun normalize(@RequestParam("dryRun", defaultValue = "false") dryRun: Boolean): PlaceNormalizationView =
        placeNormalizationService.start(dryRun)

    // 마지막 채우기의 상태. 서버가 뜬 뒤 돌린 적이 없으면 404
    @RolesAllowed(UserRole.Name.ADMIN)
    @GetMapping("/normalization")
    fun normalization(): PlaceNormalizationView = placeNormalizationService.status()
        ?: throw NotFoundException("장소 채우기를 돌린 적이 없습니다", "No place normalization run")
}

data class PlaceSearchResponse(val items: List<PlaceCandidateResponse>, val source: String) {
    companion object {
        fun from(search: PlaceSearch) =
            PlaceSearchResponse(search.items.map(PlaceCandidateResponse::from), search.source.name)
    }
}

data class PlaceReverseResponse(val item: PlaceCandidateResponse?)

data class PlaceCandidateResponse(
    val name: String?,
    val address: String,
    val jibunAddress: String?,
    val short: String?,
    val regionCode: String?,
    val lat: Double?,
    val lng: Double?,
    val buildingId: String?,
) {
    companion object {
        fun from(candidate: PlaceCandidate) = with(candidate) {
            PlaceCandidateResponse(name, address, jibunAddress, short, regionCode, lat, lng, buildingId?.value)
        }
    }
}

data class PlaceDetailsResponse(val dongs: List<PlaceDong>, val units: List<PlaceUnit>, val truncated: Boolean) {
    companion object {
        fun from(details: PlaceDetails) = PlaceDetailsResponse(details.dongs, details.units, details.truncated)
    }
}
