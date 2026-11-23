package io.wid.dearby.adaptor.web.v1.regions

import io.wid.dearby.adaptor.web.v1.programs.ProgramGroupListResponse
import io.wid.dearby.application.activity.ActivityLocationFilter
import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.RegionActivityCounts
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.application.program.RegionSummary
import io.wid.dearby.domain.region.Region
import jakarta.annotation.security.PermitAll
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.text.Collator
import java.util.Locale

// 지역(docs/api/region-field.md, #106): 시 · 도 목록, 시 · 도 하나, 그 시 · 도의 프로그램. 모두 토큰 없이(@PermitAll).
// 지역은 활동 장소로 정해지는 프로그램 묶음이라 ProgramService가 센다. 경로의 code는 시도 약칭이다(없는 코드 404).
// 지역 색인(2026-11-23): 시 · 도마다 활동 수와 그 아래 시 · 군 · 구(활동이 있는 곳만), 목록에는 온라인 활동 수를 더한다(ActivityService가 센다)
@RestController
@RequestMapping("/v1/regions")
class RegionController(private val programService: ProgramService, private val activityService: ActivityService) {

    // 시 · 도 16곳(고정 순서)과 프로그램 수 · 활동 수 · 시 · 군 · 구, 온라인 묶음
    @PermitAll
    @GetMapping
    fun list(): RegionListResponse {
        val counts = activityService.regionCounts()
        return RegionListResponse(
            programService.regions().map { RegionResponse.from(it, counts) },
            OnlineRegionResponse(counts.online, counts.onlinePrograms),
        )
    }

    @PermitAll
    @GetMapping("/{code}")
    fun get(@PathVariable("code") code: String) =
        RegionResponse.from(programService.region(code), activityService.regionCounts())

    // 그 시 · 도의 프로그램(최근 활동 순)과 그 시 · 도 활동의 개수 합. page는 0부터, size는 1~100(기본 20). 범위 밖이면 400
    @PermitAll
    @GetMapping("/{code}/programs")
    fun listPrograms(
        @PathVariable("code") code: String,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
    ) = ProgramGroupListResponse.from(programService.listByRegion(code, page, size))
}

// 시 · 도 하나. code는 화면에 그대로 보이는 약칭이다. programCount는 공개 프로그램 수, activityCount는 공개 목록에 나오는 그 시 · 도 활동 수,
// cities는 그 시 · 도에서 활동이 있는 시 · 군 · 구(활동이 많은 순, 같으면 이름 순)
data class RegionResponse(
    val code: String,
    val programCount: Int,
    val activityCount: Int,
    val cities: List<CityResponse>,
) {
    companion object {
        private val NAME_ORDER: Collator = Collator.getInstance(Locale.KOREAN)

        fun from(region: RegionSummary, counts: RegionActivityCounts) = RegionResponse(
            region.code,
            region.programCount,
            counts.provinces[region.code] ?: 0,
            counts.cities.filterKeys { it.province == region.code }
                .entries
                .sortedWith(compareByDescending<Map.Entry<Region, Int>> { it.value }.thenBy(NAME_ORDER) { it.key.city })
                .map { (city, count) -> CityResponse(city.label, city.city!!, count, counts.cityPrograms[city] ?: 0) },
        )
    }
}

// 시 · 군 · 구 하나. code는 목록 조건 region에 넣는 값("서울 관악구"), name은 시 · 군 · 구 이름("관악구"). programCount는 그 활동이
// 딸린 프로그램(시리즈) 수로 같은 region의 발견 목록 줄 수다(2026-11-24, 시 · 도의 programCount와 같은 뜻)
data class CityResponse(val code: String, val name: String, val activityCount: Int, val programCount: Int)

// 온라인 묶음(계약: 온라인 활동은 지역 거르기에서 따로 "온라인" 묶음). code는 목록 조건 region에 넣는 값. programCount는 온라인 활동이
// 딸린 프로그램(시리즈) 수로 발견 목록(region=온라인 · online=true)의 줄 수다
data class OnlineRegionResponse(
    val activityCount: Int,
    val programCount: Int,
    val code: String = ActivityLocationFilter.ONLINE,
)

// 쪽이 없는 전체 목록이라 totalCount는 items의 수다(목록 응답의 모양을 맞춘다). online은 시 · 도에 넣지 않는 온라인 묶음이다
data class RegionListResponse(
    val items: List<RegionResponse>,
    val online: OnlineRegionResponse,
    val totalCount: Int = items.size,
)
