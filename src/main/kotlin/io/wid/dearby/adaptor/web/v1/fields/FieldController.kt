package io.wid.dearby.adaptor.web.v1.fields

import io.wid.dearby.adaptor.web.v1.programs.ProgramGroupListResponse
import io.wid.dearby.application.program.FieldSummary
import io.wid.dearby.application.program.ProgramService
import jakarta.annotation.security.PermitAll
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 분야(docs/api/region-field.md, #106): 분야 목록, 분야 하나, 그 분야의 프로그램. 모두 토큰 없이(@PermitAll).
// 분야는 태그이고 id는 태그 id다(docs/api/program.md "태그"). UUID가 아닌 id는 400, 없는 태그는 404
@RestController
@RequestMapping("/v1/fields")
class FieldController(private val programService: ProgramService) {

    // 모든 태그를 공개 프로그램이 많은 순(같으면 이름 순)으로. 필터 구성(#98)이 생기면 그 분야 섹션의 태그로 좁힌다
    // recruiting=true면 발견의 분야 칩(docs/api/discover.md "분야"): 모집 중이거나 모집 예정인 활동이 있는 공개 프로그램이 붙은 태그만,
    // programCount도 그런 프로그램의 수다
    @PermitAll
    @GetMapping
    fun list(@RequestParam("recruiting", defaultValue = "false") recruiting: Boolean) = FieldListResponse(
        (if (recruiting) programService.recruitingFields() else programService.fields()).map(FieldResponse::from),
    )

    @PermitAll
    @GetMapping("/{id}")
    fun get(@PathVariable("id") id: UUID) = FieldResponse.from(programService.field(id))

    // 그 태그를 붙인 프로그램(최근 활동 순)과 그 프로그램들의 활동 개수 합. page · size는 지역과 같다
    @PermitAll
    @GetMapping("/{id}/programs")
    fun listPrograms(
        @PathVariable("id") id: UUID,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
    ) = ProgramGroupListResponse.from(programService.listByField(id, page, size))
}

// 분야 하나: 태그 id와 이름, 그 태그를 붙인 공개 프로그램 수
data class FieldResponse(val id: UUID, val name: String, val programCount: Int) {
    companion object {
        fun from(field: FieldSummary) = FieldResponse(field.tag.id, field.tag.name, field.programCount)
    }
}

// 쪽이 없는 전체 목록이라 totalCount는 items의 수다
data class FieldListResponse(val items: List<FieldResponse>, val totalCount: Int = items.size)
