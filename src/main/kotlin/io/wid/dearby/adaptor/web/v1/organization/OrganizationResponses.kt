package io.wid.dearby.adaptor.web.v1.organization

import io.wid.dearby.application.organization.OrganizationDetail
import io.wid.dearby.application.organization.OrganizationPage
import io.wid.dearby.application.organization.OrganizationView
import java.util.UUID

// 조직 하나(조회·만들기·고치기 응답). ancestors는 최상위부터 바로 위 상위 조직까지라 경로 줄(삼성 › 삼성전자)은 ancestors 뒤에
// 이 조직을 붙이면 되고, 마지막이 바로 위 상위 조직이다. 하위 조직은 싣지 않는다(GET /v1/organizations/{id}/children).
// logoUrl은 보여 줄 로고이고 logoInherited가 true면 상위 조직의 로고다(이 조직에 저장한 로고는 없다). 고치기는 전체 바꾸기라
// 이때 logoUrl을 그대로 보내면 상위 로고가 이 조직의 로고로 저장된다. verified는 확인 여부다(#139, 공개 조회에서는 늘 true이고
// false는 관리자만 본다). 칸은 ancestors 뒤에 더했다
data class OrganizationResponse(
    val id: UUID,
    val name: String,
    val logoUrl: String?,
    val logoInherited: Boolean,
    val brandColor: String?,
    val initial: String,
    val ancestors: List<OrganizationSummaryResponse>,
    val verified: Boolean,
) {
    companion object {
        // logoUrl·logoInherited는 OrganizationView의 값이다(organization.logoUrl은 저장한 로고)
        fun from(organizationDetail: OrganizationDetail) = with(organizationDetail.organization) {
            OrganizationResponse(
                id = organization.id,
                name = organization.name,
                logoUrl = logoUrl,
                logoInherited = logoInherited,
                brandColor = organization.brandColor,
                initial = organization.initial,
                ancestors = organizationDetail.ancestors.map(OrganizationSummaryResponse::from),
                verified = organization.verified,
            )
        }
    }
}

// 목록·상위·하위 조직 요약: 썸네일(로고, 없으면 색 바탕 첫 글자)과 이름. 그 조직 화면은 id로 연다.
// logoUrl은 상세처럼 상위 조직의 로고를 이어 쓴 값일 수 있다(보여 주기만 하므로 logoInherited는 싣지 않는다)
data class OrganizationSummaryResponse(
    val id: UUID,
    val name: String,
    val logoUrl: String?,
    val brandColor: String?,
    val initial: String,
) {
    companion object {
        fun from(organizationView: OrganizationView) = with(organizationView) {
            OrganizationSummaryResponse(
                organization.id,
                organization.name,
                logoUrl,
                organization.brandColor,
                organization.initial,
            )
        }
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
