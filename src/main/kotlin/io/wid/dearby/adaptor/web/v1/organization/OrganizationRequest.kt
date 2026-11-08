package io.wid.dearby.adaptor.web.v1.organization

import io.wid.dearby.application.organization.OrganizationDraft
import io.wid.dearby.domain.organization.OrganizationSlug
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.util.UUID

// 만들기·고치기 본문(POST /v1/organizations, PUT /v1/organizations/{id}). 고치기도 전체 바꾸기라 빠진 칸은 지워진다.
// logoUrl은 https 주소, brandColor는 #RRGGBB(대소문자 무관, 대문자로 저장), initial은 한 글자(비우면 이름 첫 글자)
data class OrganizationRequest(
    @field:Size(min = OrganizationSlug.MIN_LENGTH, max = OrganizationSlug.MAX_LENGTH)
    @field:Pattern(regexp = OrganizationSlug.PATTERN)
    val slug: String,
    @field:NotBlank @field:Size(max = 100) val name: String,
    @field:Size(max = 1000) val description: String? = null,
    val parentId: UUID? = null,
    @field:Size(max = 500) @field:Pattern(regexp = "^https://\\S+$") val logoUrl: String? = null,
    @field:Pattern(regexp = "^#[0-9A-Fa-f]{6}$") val brandColor: String? = null,
    @field:Pattern(regexp = "^\\S$") val initial: String? = null,
) {
    fun toDraft() = OrganizationDraft(slug, name, description, parentId, logoUrl, brandColor, initial)
}
