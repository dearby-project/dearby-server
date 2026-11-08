package io.wid.dearby.application.organization

import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationId

// 관리자가 조직을 만들거나 고칠 때 보내는 값(POST·PUT /v1/organizations). 형식(slug·색·길이)은 요청 DTO가 먼저 확인한다.
// 고치기도 전체 바꾸기라 비운 칸은 지워진다. initial을 비우면 이름의 첫 글자를 쓴다
data class OrganizationDraft(
    val slug: String,
    val name: String,
    val description: String?,
    val parentId: OrganizationId?,
    val logoUrl: String?,
    val brandColor: String?,
    val initial: String?,
) {
    // 이름·소개는 앞뒤 공백을 지우고(빈 소개는 null) 색은 대문자로 맞춘다
    fun toOrganization(id: OrganizationId): Organization {
        val trimmedName = name.trim()
        return Organization(
            id = id,
            slug = slug,
            name = trimmedName,
            description = description?.trim()?.ifEmpty { null },
            parentId = parentId,
            logoUrl = logoUrl,
            brandColor = brandColor?.uppercase(),
            initial = initial ?: String(Character.toChars(trimmedName.codePointAt(0))),
        )
    }
}
