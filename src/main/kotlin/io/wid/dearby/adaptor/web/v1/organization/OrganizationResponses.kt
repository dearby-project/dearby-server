package io.wid.dearby.adaptor.web.v1.organization

import io.wid.dearby.application.organization.OrganizationDetail
import io.wid.dearby.application.organization.OrganizationPage
import io.wid.dearby.domain.organization.Organization
import java.util.UUID

// 조직 하나(조회·만들기·고치기 응답). ancestors는 최상위부터 바로 위 상위 조직까지라 경로 줄(삼성 › 삼성전자)은 ancestors 뒤에
// 이 조직을 붙이면 되고, 마지막이 바로 위 상위 조직이다. 하위 조직은 싣지 않는다(GET /v1/organizations/{id}/children)
data class OrganizationResponse(
    val id: UUID,
    val name: String,
    val logoUrl: String?,
    val brandColor: String?,
    val initial: String,
    val ancestors: List<OrganizationSummaryResponse>,
) {
    companion object {
        fun from(organizationDetail: OrganizationDetail) = with(organizationDetail.organization) {
            OrganizationResponse(
                id = id,
                name = name,
                logoUrl = logoUrl,
                brandColor = brandColor,
                initial = initial,
                ancestors = organizationDetail.ancestors.map(OrganizationSummaryResponse::from),
            )
        }
    }
}

// 목록·상위·하위 조직 요약: 썸네일(로고, 없으면 색 바탕 첫 글자)과 이름. 그 조직 화면은 id로 연다
data class OrganizationSummaryResponse(
    val id: UUID,
    val name: String,
    val logoUrl: String?,
    val brandColor: String?,
    val initial: String,
) {
    companion object {
        fun from(organization: Organization) = OrganizationSummaryResponse(
            organization.id,
            organization.name,
            organization.logoUrl,
            organization.brandColor,
            organization.initial,
        )
    }
}

// 목록·하위 조직 목록 응답. totalCount는 쪽과 관계없는 전체 수(목록은 모든 조직, 하위 조직 목록은 그 조직의 바로 아래 조직)
data class OrganizationListResponse(val items: List<OrganizationSummaryResponse>, val totalCount: Int) {
    companion object {
        fun from(organizationPage: OrganizationPage) = OrganizationListResponse(
            organizationPage.organizations.map(OrganizationSummaryResponse::from),
            organizationPage.totalCount,
        )
    }
}
