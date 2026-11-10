package io.wid.dearby.application.organization

import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.upload.UploadId

// 관리자가 조직을 만들거나 고칠 때 보내는 값(POST·PUT /v1/organizations). 형식(색·길이)은 요청 DTO가 먼저 확인하고
// 정리와 규칙은 Organization이 맡는다. 고치기도 전체 바꾸기라 비운 칸은 지워진다. initial을 비우면 이름의 첫 글자를 쓴다.
// logoUploadId는 올린 로고(#130)이고 logoUrl과 함께 오지 않는다(요청 DTO가 막는다). 붙이면 그 공개 주소가 logoUrl이 된다
data class OrganizationDraft(
    val name: String,
    val parentId: OrganizationId?,
    val logoUrl: String?,
    val brandColor: String?,
    val initial: String?,
    val logoUploadId: UploadId? = null,
)
