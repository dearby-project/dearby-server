package io.wid.dearby.application.program

import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramImage
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.tag.TagId

// 관리자가 프로그램을 만들거나 고칠 때 보내는 값(POST·PUT /v1/programs). 형식(색·길이·이미지 크기)은 요청 DTO가 먼저 확인하고
// 정리와 규칙은 Program이 맡는다. 고치기도 전체 바꾸기라 비운 칸은 지워진다
data class ProgramDraft(
    val organizationId: OrganizationId,
    val name: String,
    val kind: ProgramKind,
    val description: String?,
    val brandColor: String?,
    val cover: ProgramImage?,
    val logo: ProgramImage?,
    val websiteUrl: String?,
    val tagIds: List<TagId>,
)
