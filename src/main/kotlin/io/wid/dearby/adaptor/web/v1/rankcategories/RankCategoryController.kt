package io.wid.dearby.adaptor.web.v1.rankcategories

import io.wid.dearby.adaptor.web.preferredLanguage
import io.wid.dearby.application.rank.RankCategoryNode
import io.wid.dearby.application.rank.RankCategoryService
import io.wid.dearby.domain.Language
import io.wid.dearby.domain.LocalizedText
import io.wid.dearby.domain.rank.RankCategory
import io.wid.dearby.domain.rank.RankCategoryPath
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.PositiveOrZero
import jakarta.validation.constraints.Size
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 직급 분류(docs/api/rank-category.md, #225). 직무 분류 컨트롤러와 같은 모양이다: 나무는 토큰 없이(@PermitAll),
// 만들기·고치기·지우기는 관리자만(@RolesAllowed ADMIN), 형식이 틀린 본문은 인가보다 먼저 400(@Valid).
// 응답의 name은 Accept-Language로 고른 글 하나이고 분류 자체(나무의 노드, 만들기·고치기 응답)에는 모든 언어의 글 names도 싣는다
@RestController
@RequestMapping("/v1/rank-categories")
class RankCategoryController(private val rankCategoryService: RankCategoryService) {

    @PermitAll
    @GetMapping
    fun tree(
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ): RankCategoryTreeResponse {
        val language = preferredLanguage(acceptLanguage)
        return RankCategoryTreeResponse(rankCategoryService.tree().map { RankCategoryNodeResponse.from(it, language) })
    }

    // 201과 만든 분류. 없는 부모 400, 같은 부모 아래 같은 한국어 이름(대소문자 무시)이 있으면 409 RANK_CATEGORY_NAME_TAKEN
    @RolesAllowed(UserRole.Name.ADMIN)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @Valid @RequestBody request: RankCategoryRequest,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ) = RankCategoryResponse.from(
        rankCategoryService.create(request.parentId, request.name.toLocalizedText(), request.position, request.aliases),
        preferredLanguage(acceptLanguage),
    )

    // 전체 바꾸기(부모·이름·순서, 별칭은 빼면 유지). 없는 분류 404, 자기 자신이나 그 아래 분류를 부모로 고르면 400
    @RolesAllowed(UserRole.Name.ADMIN)
    @PutMapping("/{id}")
    fun update(
        @PathVariable("id") id: UUID,
        @Valid @RequestBody request: RankCategoryRequest,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ) = RankCategoryResponse.from(
        rankCategoryService.update(
            id,
            request.parentId,
            request.name.toLocalizedText(),
            request.position,
            request.aliases,
        ),
        preferredLanguage(acceptLanguage),
    )

    // 없는 분류 404, 아래 분류가 있으면 409 HAS_CHILDREN
    @RolesAllowed(UserRole.Name.ADMIN)
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable("id") id: UUID) = rankCategoryService.delete(id)
}

// 만들기·고치기 본문. parentId가 null이면 맨 위 단계, position은 0 이상(작을수록 앞). aliases는 검색 전용 글 목록(20개까지, 하나는 30자까지):
// 빼거나 null이면 만들기는 빈 목록, 고치기는 있던 별칭 그대로이고 빈 목록이면 비운다
data class RankCategoryRequest(
    val parentId: UUID? = null,
    @field:Valid val name: RankCategoryNameBody,
    @field:PositiveOrZero val position: Int,
    @field:Size(max = RankCategory.ALIASES_MAX_COUNT) val aliases: List<
        @Size(max = RankCategory.NAME_MAX_LENGTH)
        String,
        >? =
        null,
)

// 언어마다의 이름 {ko, en}: 한국어는 필수, 영어는 선택(빼거나 null이나 빈 글이면 영어 없음). 언어마다 앞뒤 공백을 지운 30자까지, 한 줄.
// 모르는 언어 키는 읽지 않고 버린다. 길이 상수가 직급 분류에 묶여 있어 직무 분류의 본문과 따로 둔다
data class RankCategoryNameBody(
    @field:NotBlank @field:Size(max = RankCategory.NAME_MAX_LENGTH) val ko: String,
    @field:Size(max = RankCategory.NAME_MAX_LENGTH) val en: String? = null,
) {
    fun toLocalizedText() = LocalizedText(ko, en)
}

// 조상 사슬의 항목. name은 고른 언어의 글
data class RankCategorySummaryResponse(val id: UUID, val name: String)

// 만들기·고치기 응답: 분류 하나(name은 고른 언어의 글, names는 모든 언어의 글)와 조상 사슬(맨 위부터 바로 위 부모까지, 맨 위 단계면 빈 목록)
data class RankCategoryResponse(
    val id: UUID,
    val parentId: UUID?,
    val name: String,
    val names: LocalizedText,
    val position: Int,
    val aliases: List<String>,
    val ancestors: List<RankCategorySummaryResponse>,
) {
    companion object {
        fun from(path: RankCategoryPath, language: Language?) = with(path.category) {
            RankCategoryResponse(
                id,
                parentId,
                name.pick(language),
                name,
                position,
                aliases,
                path.ancestors.map { RankCategorySummaryResponse(it.id, it.name.pick(language)) },
            )
        }
    }
}

// 나무의 분류 하나(name·names는 만들기·고치기 응답과 같다)와 아래 분류(position 순, 같으면 한국어 이름 순, 없으면 빈 목록)
data class RankCategoryNodeResponse(
    val id: UUID,
    val name: String,
    val names: LocalizedText,
    val position: Int,
    val aliases: List<String>,
    val children: List<RankCategoryNodeResponse>,
) {
    companion object {
        fun from(node: RankCategoryNode, language: Language?): RankCategoryNodeResponse = with(node.category) {
            RankCategoryNodeResponse(
                id,
                name.pick(language),
                name,
                position,
                aliases,
                node.children.map { from(it, language) },
            )
        }
    }
}

data class RankCategoryTreeResponse(val items: List<RankCategoryNodeResponse>)
