package io.wid.dearby.adaptor.web.v1.organization

import io.wid.dearby.application.organization.OrganizationDraft
import io.wid.dearby.domain.organization.Organization
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.util.UUID

// 만들기·고치기 본문(POST /v1/organizations, PUT /v1/organizations/{id}). 고치기도 전체 바꾸기라 빠진 칸은 지워진다.
// logoUrl은 https 주소, logoUploadId는 ORGANIZATION_LOGO 용도로 올린 로고의 업로드 id(#130, 둘 중 하나만),
// brandColor는 #RRGGBB(대소문자 무관, 대문자로 저장), initial은 한 글자(비우면 이름 첫 글자).
// 형식은 Organization 규칙의 값으로 인가보다 먼저 본다(@Valid). 정리와 나머지 규칙은 Organization이 맡는다
data class OrganizationRequest(
    @field:NotBlank @field:Size(max = Organization.NAME_MAX_LENGTH) val name: String,
    val parentId: UUID? = null,
    @field:Size(max = Organization.LOGO_URL_MAX_LENGTH)
    @field:Pattern(regexp = Organization.LOGO_URL_PATTERN)
    val logoUrl: String? = null,
    @field:Pattern(regexp = Organization.BRAND_COLOR_PATTERN) val brandColor: String? = null,
    @field:Pattern(regexp = Organization.INITIAL_PATTERN) val initial: String? = null,
    val logoUploadId: UUID? = null,
) {
    // 로고 주소와 업로드 id는 함께 보내지 않는다(400 "요청 값이 올바르지 않습니다: logoUrlOrUploadId")
    @get:AssertTrue
    val logoUrlOrUploadId: Boolean
        get() = logoUrl == null || logoUploadId == null

    fun toDraft() = OrganizationDraft(name, parentId, logoUrl, brandColor, initial, logoUploadId)
}

// 확인하기 본문(PATCH /v1/organizations/{id}, #139). 확인을 되돌리지 않으므로 true만 받는다(false는 400, 빠짐은 읽을 수 없는 본문 400)
data class OrganizationVerifyRequest(val verified: Boolean)
