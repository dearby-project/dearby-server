package io.wid.dearby.adaptor.web.v1.tags

import io.wid.dearby.application.tag.TagPage
import io.wid.dearby.application.tag.TagService
import io.wid.dearby.domain.tag.Tag
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 태그 사전(docs/api/program.md "태그"). 목록은 토큰 없이(@PermitAll), 만들기·이름 바꾸기·지우기는 관리자만(@RolesAllowed ADMIN).
// 형식이 틀린 본문은 인가보다 먼저 400이다(@Valid가 핸들러 호출 전에 돈다). UUID가 아닌 id도 400(ApiExceptionHandler)
@RestController
@RequestMapping("/v1/tags")
class TagController(private val tagService: TagService) {

    // 이름 순 목록. page는 0부터, size는 1~100(기본 20). 범위 밖이면 400
    @PermitAll
    @GetMapping
    fun list(
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
    ) = TagListResponse.from(tagService.list(page, size))

    // 201과 만든 태그. 같은 이름(대소문자 무시)의 태그가 있으면 409 TAG_NAME_TAKEN
    @RolesAllowed(UserRole.Name.ADMIN)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@Valid @RequestBody request: TagRequest) = TagResponse.from(tagService.create(request.name))

    // 이름 바꾸기. 없는 태그 404, 같은 이름의 다른 태그가 있으면 409 TAG_NAME_TAKEN
    @RolesAllowed(UserRole.Name.ADMIN)
    @PutMapping("/{id}")
    fun rename(@PathVariable("id") id: UUID, @Valid @RequestBody request: TagRequest) =
        TagResponse.from(tagService.rename(id, request.name))

    // 없는 태그 404, 이 태그를 붙인 곳(프로그램)이 있으면 409 TAG_IN_USE
    @RolesAllowed(UserRole.Name.ADMIN)
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable("id") id: UUID) = tagService.delete(id)
}

// 만들기·이름 바꾸기 본문. 앞뒤 공백을 지운 30자까지이고 공백뿐이면 400
data class TagRequest(@field:NotBlank @field:Size(max = Tag.NAME_MAX_LENGTH) val name: String)

// 태그 하나. 목록·만들기·이름 바꾸기 응답과 프로그램의 tags 항목이 같은 모양이다
data class TagResponse(val id: UUID, val name: String) {
    companion object {
        fun from(tag: Tag) = TagResponse(tag.id, tag.name)
    }
}

// totalCount는 쪽과 관계없는 전체 태그 수
data class TagListResponse(val items: List<TagResponse>, val totalCount: Int) {
    companion object {
        fun from(tagPage: TagPage) = TagListResponse(tagPage.tags.map(TagResponse::from), tagPage.totalCount)
    }
}
