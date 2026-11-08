package io.wid.dearby.adaptor.web.v1.organization

import io.wid.dearby.application.organization.OrganizationDetail
import io.wid.dearby.application.organization.OrganizationPage
import io.wid.dearby.domain.organization.Organization
import java.util.UUID

// 조직 하나(조회·만들기·고치기 응답). ancestors는 최상위부터 바로 위 상위 조직까지라 경로 줄(삼성 › 삼성전자)은 ancestors 뒤에
// 이 조직을 붙이면 되고, 마지막이 바로 위 상위 조직이다. children은 바로 아래 하위 조직(이름 순)
data class OrganizationResponse(
    val id: UUID,
    val slug: String,
    val name: String,
    val description: String?,
    val logoUrl: String?,
    val brandColor: String?,
    val initial: String,
    val ancestors: List<OrganizationSummaryResponse>,
    val children: List<OrganizationSummaryResponse>,
) {
    companion object {
        fun from(organizationDetail: OrganizationDetail) = with(organizationDetail.organization) {
            OrganizationResponse(
                id = id,
                slug = slug,
                name = name,
                description = description,
                logoUrl = logoUrl,
                brandColor = brandColor,
                initial = initial,
                ancestors = organizationDetail.ancestors.map(OrganizationSummaryResponse::from),
                children = organizationDetail.children.map(OrganizationSummaryResponse::from),
            )
        }
    }
}

// 목록·상위·하위 조직 요약: 썸네일(로고, 없으면 색 바탕 첫 글자)과 이름·주소
data class OrganizationSummaryResponse(
    val id: UUID,
    val slug: String,
    val name: String,
    val logoUrl: String?,
    val brandColor: String?,
    val initial: String,
) {
    companion object {
        fun from(organization: Organization) = OrganizationSummaryResponse(
            organization.id,
            organization.slug,
            organization.name,
            organization.logoUrl,
            organization.brandColor,
            organization.initial,
        )
    }
}

// totalCount는 전체 조직 수(쪽과 무관)
data class OrganizationListResponse(val items: List<OrganizationSummaryResponse>, val totalCount: Int) {
    companion object {
        fun from(organizationPage: OrganizationPage) = OrganizationListResponse(
            organizationPage.organizations.map(OrganizationSummaryResponse::from),
            organizationPage.totalCount,
        )
    }
}
