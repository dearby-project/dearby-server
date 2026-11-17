package io.wid.dearby.adaptor.web.v1.organization

import com.fasterxml.jackson.annotation.JsonUnwrapped
import io.wid.dearby.application.organization.OrganizationDetail
import io.wid.dearby.application.organization.OrganizationPage
import io.wid.dearby.application.organization.OrganizationView
import io.wid.dearby.domain.organization.AutoLogo
import java.time.OffsetDateTime
import java.util.UUID

// 조직 하나(조회·만들기·고치기 응답). ancestors는 최상위부터 바로 위 상위 조직까지라 경로 줄(삼성 › 삼성전자)은 ancestors 뒤에
// 이 조직을 붙이면 되고, 마지막이 바로 위 상위 조직이다. 하위 조직은 싣지 않는다(GET /v1/organizations/{id}/children).
// logoUrl은 보여 줄 로고이고 logoInherited가 true면 상위 조직의 로고다(이 조직에 저장한 로고는 없다). 고치기는 전체 바꾸기라
// 이때 logoUrl을 그대로 보내면 상위 로고가 이 조직의 로고로 저장된다. verified는 확인 여부다(#139, 공개 조회에서는 늘 true이고
// false는 관리자만 본다). 칸은 ancestors 뒤에 더했다. kind부터는 #176에서 더한 칸이다: 종류 · 학교 세부 · 홈페이지 도메인 · 주소 · 좌표 ·
// 식별 번호 · 연도별 표시(비어 있으면 null이나 빈 목록). autoIconUrl(보여 줄 자동 아이콘, 상위 것을 이어 쓸 수 있다) · wideLogoUrl(이 조직의
// 가로 로고) · autoLogo(출처)는 로고 자동 받기의 칸이다. region(#212)은 주소에서 계산한 지역이다(요약과 같다)
data class OrganizationResponse(
    val id: UUID,
    val name: String,
    val logoUrl: String?,
    val logoInherited: Boolean,
    val brandColor: String?,
    val initial: String,
    val ancestors: List<OrganizationSummaryResponse>,
    val verified: Boolean,
    val kind: String?,
    val school: SchoolBody?,
    val homepageDomain: String?,
    val address: AddressBody?,
    val coordinates: CoordinatesBody?,
    val identifiers: List<IdentifierBody>,
    val designations: List<DesignationBody>,
    val autoIconUrl: String?,
    val autoIconInherited: Boolean,
    val wideLogoUrl: String?,
    val autoLogo: AutoLogoResponse,
    val region: String?,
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
                kind = organization.attributes.kind?.name,
                school = organization.attributes.school?.let(SchoolBody::from),
                homepageDomain = organization.attributes.homepageDomain,
                address = organization.attributes.address?.let(AddressBody::from),
                coordinates = organization.attributes.coordinates?.let(CoordinatesBody::from),
                identifiers = organizationDetail.identifiers.map(IdentifierBody::from),
                designations = organizationDetail.designations.map(DesignationBody::from),
                autoIconUrl = autoIconUrl,
                autoIconInherited = autoIconInherited,
                wideLogoUrl = organization.autoLogo.wideUrl,
                autoLogo = AutoLogoResponse.from(organization.autoLogo),
                region = organization.attributes.address?.region,
            )
        }
    }
}

// 조직 한 건 조회(GET /v1/organizations/{id})의 응답: 조직에 팔로워 수와 내가 팔로우했는지(비로그인이면 null)를 더한다(docs/api/follow.md).
// 만들기 · 고치기 응답에는 붙이지 않는다
data class OrganizationPageResponse(
    @get:JsonUnwrapped val organization: OrganizationResponse,
    val followerCount: Int,
    val following: Boolean?,
)

// 목록·상위·하위 조직 요약: 썸네일(로고, 없으면 색 바탕 첫 글자)과 이름. 그 조직 화면은 id로 연다.
// logoUrl은 상세처럼 상위 조직의 로고를 이어 쓴 값일 수 있다(보여 주기만 하므로 logoInherited는 싣지 않는다).
// kind · homepageDomain(#176)은 썸네일용이다: 로고가 없으면 클라이언트가 도메인으로 회사 로고(Brandfetch)를, 그것도 없으면 종류 아이콘을 그린다.
// ancestorNames(#176)는 최상위부터 바로 위 상위 조직까지의 이름이다(목록 · 검색의 "서울대학교 › 공과대학 › 컴퓨터공학부").
// region(#212)은 주소에서 계산한 "시도 약칭 + 시군구"다(같은 이름의 학교를 가른다, 주소를 못 읽으면 null)
data class OrganizationSummaryResponse(
    val id: UUID,
    val name: String,
    val logoUrl: String?,
    val brandColor: String?,
    val initial: String,
    val kind: String?,
    val homepageDomain: String?,
    val ancestorNames: List<String>,
    val autoIconUrl: String?,
    val region: String?,
) {
    companion object {
        fun from(organizationView: OrganizationView) = with(organizationView) {
            OrganizationSummaryResponse(
                organization.id,
                organization.name,
                logoUrl,
                organization.brandColor,
                organization.initial,
                organization.attributes.kind?.name,
                organization.attributes.homepageDomain,
                ancestorNames,
                autoIconUrl,
                organization.attributes.address?.region,
            )
        }
    }
}

// 자동 로고의 출처(#176): 받은 이미지의 원래 주소 · 받은 시각 · 막았는지. 받은 방식은 늘 자동이다
data class AutoLogoResponse(
    val iconSourceUrl: String?,
    val wideSourceUrl: String?,
    val fetchedAt: OffsetDateTime?,
    val blocked: Boolean,
) {
    companion object {
        fun from(autoLogo: AutoLogo) =
            AutoLogoResponse(autoLogo.iconSourceUrl, autoLogo.wideSourceUrl, autoLogo.fetchedAt, autoLogo.blocked)
    }
}

// 목록·하위 조직 목록 응답. totalCount는 쪽과 관계없는 전체 수(목록은 모든 조직, 하위 조직 목록은 그 조직의 바로 아래 조직)
data class OrganizationListResponse(val items: List<OrganizationListItemResponse>, val totalCount: Int) {
    companion object {
        fun from(organizationPage: OrganizationPage) = OrganizationListResponse(
            organizationPage.organizations.map {
                val id = it.organization.id
                OrganizationListItemResponse(
                    OrganizationSummaryResponse.from(it),
                    organizationPage.childCounts[id] ?: 0,
                    id in organizationPage.businessGroups,
                )
            },
            organizationPage.totalCount,
        )
    }
}

// 목록 · 하위 조직 목록의 항목(#210): 요약과 같은 칸에 나무 화면이 쓰는 두 칸을 더한다. childCount는 확인된 바로 아래 하위 조직 수
// (0이 아니면 펼친다), isBusinessGroup은 공정위 기업집단인지("그룹"을 붙인다)다. 요약(ancestors · 프로그램 · 프로필)에는 싣지 않는다
data class OrganizationListItemResponse(
    @get:JsonUnwrapped val summary: OrganizationSummaryResponse,
    val childCount: Int,
    val isBusinessGroup: Boolean,
)
