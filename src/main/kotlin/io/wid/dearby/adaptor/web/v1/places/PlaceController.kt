package io.wid.dearby.adaptor.web.v1.places

import io.wid.dearby.application.place.PlaceNormalizationService
import io.wid.dearby.application.place.PlaceNormalizationView
import io.wid.dearby.application.place.PlaceSearchService
import io.wid.dearby.application.place.required.PlaceCandidate
import io.wid.dearby.application.place.required.PlaceSearch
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

    // 검색어(2~80자)로 찾은 후보. size는 1~10(기본 7). 400 · 429 PLACE_SEARCH_RATE_LIMITED · 502
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @GetMapping("/search")
    fun search(@RequestParam("q") query: String, @RequestParam("size", defaultValue = "7") size: Int, user: User) =
        PlaceSearchResponse.from(placeSearchService.search(user.id, query, size))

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
) {
    companion object {
        fun from(candidate: PlaceCandidate) = with(candidate) {
            PlaceCandidateResponse(name, address, jibunAddress, short, regionCode, lat, lng)
        }
    }
}
