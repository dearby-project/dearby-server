package io.wid.dearby.adaptor.web.v1.programs

import io.wid.dearby.adaptor.web.v1.organization.OrganizationSummaryResponse
import io.wid.dearby.adaptor.web.v1.tags.TagResponse
import io.wid.dearby.application.organization.OrganizationDetail
import io.wid.dearby.application.program.ActivityCounts
import io.wid.dearby.application.program.OrganizationProgramPage
import io.wid.dearby.application.program.ProgramPage
import io.wid.dearby.application.program.ProgramView
import io.wid.dearby.domain.program.ProgramImage
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.program.ProgramMode
import java.time.LocalDate
import java.util.UUID

// 프로그램 하나(조회·만들기·고치기 응답과 목록의 항목이 같은 모양이다). mode는 kind가 정하는 목록(프로그램·이벤트)이다.
// cover·logo·brandColor는 이 프로그램에 넣은 값 그대로다. 없을 때 organization의 로고·색·첫 글자로 대신 그리는 것은 화면이 한다
// (docs/api/program.md "썸네일과 커버"). organization은 조직 목록의 요약에 상위 조직 사슬을 더한 것이고 logoUrl은 상위 조직의 로고를
// 이어 쓴 값일 수 있다. activityCounts·latestActivityDate는 지금 시각으로 센 활동 개수와 최근 활동 날짜다(#97)
data class ProgramResponse(
    val id: UUID,
    val name: String,
    val kind: ProgramKind,
    val mode: ProgramMode,
    val description: String?,
    val brandColor: String?,
    val cover: ProgramImage?,
    val logo: ProgramImage?,
    val websiteUrl: String?,
    val tags: List<TagResponse>,
    val organization: ProgramOrganizationResponse,
    val activityCounts: ActivityCountsResponse,
    val latestActivityDate: LocalDate?,
) {
    companion object {
        fun from(programView: ProgramView) = with(programView.program) {
            ProgramResponse(
                id = id,
                name = name,
                kind = kind,
                mode = kind.mode,
                description = description,
                brandColor = brandColor,
                cover = cover,
                logo = logo,
                websiteUrl = websiteUrl,
                tags = programView.tags.map(TagResponse::from),
                organization = ProgramOrganizationResponse.from(programView.organization),
                activityCounts = ActivityCountsResponse.from(programView.activityStats.counts),
                latestActivityDate = programView.activityStats.latestActivityDate,
            )
        }
    }
}

// 프로그램을 여는 조직: 조직 요약 다섯 칸에 상위 조직 사슬(최상위부터 바로 위 상위 조직까지, 최상위 조직이면 빈 목록)을 더한다(#97).
// kind · homepageDomain은 요약의 썸네일 칸이고 ancestors 뒤에 더했다(#176)
// 시안 ⑥의 조직 드롭다운(이 조직부터 위로)은 ancestors를 거꾸로 이 조직 뒤에 붙인 순서다. 사슬의 항목은 요약 모양이다
data class ProgramOrganizationResponse(
    val id: UUID,
    val name: String,
    val logoUrl: String?,
    val brandColor: String?,
    val initial: String,
    val ancestors: List<OrganizationSummaryResponse>,
    val kind: String?,
    val homepageDomain: String?,
) {
    companion object {
        fun from(organizationDetail: OrganizationDetail) = with(organizationDetail.organization) {
            ProgramOrganizationResponse(
                id = organization.id,
                name = organization.name,
                logoUrl = logoUrl,
                brandColor = organization.brandColor,
                initial = organization.initial,
                ancestors = organizationDetail.ancestors.map(OrganizationSummaryResponse::from),
                kind = organization.attributes.kind?.name,
                homepageDomain = organization.attributes.homepageDomain,
            )
        }
    }
}

// 활동 개수: 모집 중, 모집 예정, 그 밖(지난 3년 안). 시안 ⑤ "n 모집 중 · n 모집 예정 · n 지난 활동"
data class ActivityCountsResponse(val open: Int, val upcoming: Int, val closed: Int) {
    companion object {
        fun from(counts: ActivityCounts) = ActivityCountsResponse(counts.open, counts.upcoming, counts.closed)
    }
}

// 목록 응답. totalCount는 쪽과 관계없는 전체 프로그램 수
data class ProgramListResponse(val items: List<ProgramResponse>, val totalCount: Int) {
    companion object {
        fun from(programPage: ProgramPage) = ProgramListResponse(
            programPage.programs.map(ProgramResponse::from),
            programPage.totalCount,
        )
    }
}

// 조직별 목록 응답. totalCount는 그 조직에 바로 딸린 프로그램 수, activityCounts는 그 프로그램들 전체의 활동 개수 합이다
// (쪽의 합이 아니다). 시안 ⑦ 개수 줄 "n 프로그램 · n 모집 중 · n 지난 활동" = totalCount · open · closed
data class OrganizationProgramListResponse(
    val items: List<ProgramResponse>,
    val totalCount: Int,
    val activityCounts: ActivityCountsResponse,
) {
    companion object {
        fun from(organizationProgramPage: OrganizationProgramPage) = with(organizationProgramPage) {
            OrganizationProgramListResponse(
                page.programs.map(ProgramResponse::from),
                page.totalCount,
                ActivityCountsResponse.from(activityCounts),
            )
        }
    }
}
