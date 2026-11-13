package io.wid.dearby.adaptor.web.v1.regions

import io.wid.dearby.adaptor.web.v1.programs.ProgramGroupListResponse
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.application.program.RegionSummary
import jakarta.annotation.security.PermitAll
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

// 지역(docs/api/region-field.md, #106): 시 · 도 목록, 시 · 도 하나, 그 시 · 도의 프로그램. 모두 토큰 없이(@PermitAll).
// 지역은 활동 장소로 정해지는 프로그램 묶음이라 ProgramService가 센다. 경로의 code는 시도 약칭이다(없는 코드 404)
@RestController
@RequestMapping("/v1/regions")
class RegionController(private val programService: ProgramService) {

    // 시 · 도 16곳(고정 순서)과 프로그램 수
    @PermitAll
    @GetMapping
    fun list() = RegionListResponse(programService.regions().map(RegionResponse::from))

    @PermitAll
    @GetMapping("/{code}")
    fun get(@PathVariable("code") code: String) = RegionResponse.from(programService.region(code))

    // 그 시 · 도의 프로그램(최근 활동 순)과 그 시 · 도 활동의 개수 합. page는 0부터, size는 1~100(기본 20). 범위 밖이면 400
    @PermitAll
    @GetMapping("/{code}/programs")
    fun listPrograms(
        @PathVariable("code") code: String,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
    ) = ProgramGroupListResponse.from(programService.listByRegion(code, page, size))
}

// 시 · 도 하나. code는 화면에 그대로 보이는 약칭이다. programCount는 공개 프로그램 수
data class RegionResponse(val code: String, val programCount: Int) {
    companion object {
        fun from(region: RegionSummary) = RegionResponse(region.code, region.programCount)
    }
}

// 쪽이 없는 전체 목록이라 totalCount는 items의 수다(목록 응답의 모양을 맞춘다)
data class RegionListResponse(val items: List<RegionResponse>, val totalCount: Int = items.size)
