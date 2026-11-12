package io.wid.dearby.adaptor.web.v1.organizationranks

import io.wid.dearby.adaptor.web.preferredLanguage
import io.wid.dearby.adaptor.web.v1.rankcategories.RankCategoryNodeResponse
import io.wid.dearby.adaptor.web.v1.rankcategories.RankCategorySummaryResponse
import io.wid.dearby.application.organizationrank.OrganizationRankService
import io.wid.dearby.application.organizationrank.OrganizationRanks
import io.wid.dearby.application.organizationrank.RankAssignments
import io.wid.dearby.application.organizationrank.RankSource
import io.wid.dearby.domain.Language
import io.wid.dearby.domain.organizationrank.RankDefaultKind
import io.wid.dearby.domain.rank.RankCategoryPath
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 조직에서 쓸 직급(docs/api/rank-category.md "조직에서 쓸 직급", #231). 조직마다 쓸 직급은 토큰 없이(@PermitAll),
// 조직에 붙이기 · 떼기와 개요 · 종류 기본값은 운영자만(@RolesAllowed ADMIN).
// 직급의 name은 Accept-Language로 고른 글 하나이고 나무 조각의 노드는 직급 분류 나무(GET /v1/rank-categories)의 노드와 같은 모양이다
@RestController
@RequestMapping("/v1")
class OrganizationRankController(private val organizationRankService: OrganizationRankService) {

    // 쓸 직급과 어디서 왔는지. 쓸 것이 없으면(종류 모름 · 기본값 비움) rankCategory가 null. 없는 조직 404, id가 UUID 모양이 아니면 400
    @PermitAll
    @GetMapping("/organizations/{id}/rank-categories")
    fun get(
        @PathVariable("id") id: UUID,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ) = OrganizationRanksResponse.from(organizationRankService.resolve(id), preferredLanguage(acceptLanguage))

    // 이 조직에 직급 분류를 붙인다(있으면 바꾼다). 응답은 붙인 뒤의 쓸 직급(source SELF). 없는 조직 404, 없는 분류 400
    @RolesAllowed(UserRole.Name.ADMIN)
    @PutMapping("/organizations/{id}/rank-categories")
    fun attach(
        @PathVariable("id") id: UUID,
        @RequestBody request: RankCategoryChoiceRequest,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ) = OrganizationRanksResponse.from(
        organizationRankService.attach(id, request.rankCategoryId),
        preferredLanguage(acceptLanguage),
    )

    // 이 조직에 붙인 직급을 뗀다(붙인 것이 없어도 204). 없는 조직 404
    @RolesAllowed(UserRole.Name.ADMIN)
    @DeleteMapping("/organizations/{id}/rank-categories")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun detach(@PathVariable("id") id: UUID) = organizationRankService.detach(id)

    // 운영자 개요: 다섯 종류의 기본값과 직급을 붙인 조직. 붙어 있거나 기본값인 직급을 지울 때(409) 어디서 뗄지 찾는다
    @RolesAllowed(UserRole.Name.ADMIN)
    @GetMapping("/organization-rank-categories")
    fun assignments(@RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?) =
        RankAssignmentsResponse.from(organizationRankService.assignments(), preferredLanguage(acceptLanguage))

    // 종류의 기본값을 정한다. 모르는 종류(소문자 포함) · 없는 분류 400
    @RolesAllowed(UserRole.Name.ADMIN)
    @PutMapping("/organization-rank-categories/defaults/{kind}")
    fun putDefault(
        @PathVariable("kind") kind: RankDefaultKind,
        @RequestBody request: RankCategoryChoiceRequest,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ) = RankDefaultResponse(
        kind,
        summaryOf(
            organizationRankService.putDefault(kind, request.rankCategoryId),
            preferredLanguage(acceptLanguage),
        ),
    )

    // 종류의 기본값을 비운다(비어 있어도 204)
    @RolesAllowed(UserRole.Name.ADMIN)
    @DeleteMapping("/organization-rank-categories/defaults/{kind}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteDefault(@PathVariable("kind") kind: RankDefaultKind) = organizationRankService.deleteDefault(kind)
}

// 붙이기 · 기본값 본문. 칸이 빠지거나 UUID가 아니면 읽을 수 없는 본문 400
data class RankCategoryChoiceRequest(val rankCategoryId: UUID)

// 직급을 붙인 조직(이름만)
data class RankOrganizationResponse(val id: UUID, val name: String)

// 쓸 직급. rankCategory는 뿌리 노드(붙인 노드나 기본값 노드와 그 아래 분류)이거나 null이다. source는 SELF(이 조직에 붙임) ·
// ANCESTOR(상위 조직에 붙임) · DEFAULT(종류 기본값) · null(쓸 것 없음). sourceOrganization은 SELF · ANCESTOR일 때 붙인 조직
data class OrganizationRanksResponse(
    val source: RankSource?,
    val sourceOrganization: RankOrganizationResponse?,
    val rankCategory: RankCategoryNodeResponse?,
) {
    companion object {
        fun from(ranks: OrganizationRanks, language: Language?) = OrganizationRanksResponse(
            ranks.source,
            ranks.attachedTo?.let { RankOrganizationResponse(it.id, it.name) },
            ranks.category?.let { RankCategoryNodeResponse.from(it, language) },
        )
    }
}

// 종류 기본값 하나. 비운 종류는 rankCategory가 null
data class RankDefaultResponse(val kind: RankDefaultKind, val rankCategory: RankCategorySummaryResponse?)

data class RankAttachmentResponse(
    val organization: RankOrganizationResponse,
    val rankCategory: RankCategorySummaryResponse,
)

data class RankAssignmentsResponse(
    val defaults: List<RankDefaultResponse>,
    val attachments: List<RankAttachmentResponse>,
) {
    companion object {
        fun from(assignments: RankAssignments, language: Language?) = RankAssignmentsResponse(
            assignments.defaults.map { (kind, path) ->
                RankDefaultResponse(kind, path?.let { summaryOf(it, language) })
            },
            assignments.attachments.map {
                RankAttachmentResponse(
                    RankOrganizationResponse(it.organization.id, it.organization.name),
                    summaryOf(it.category, language),
                )
            },
        )
    }
}

// 직급 분류의 id와 고른 언어의 이름
private fun summaryOf(path: RankCategoryPath, language: Language?) =
    RankCategorySummaryResponse(path.category.id, path.category.name.pick(language))
