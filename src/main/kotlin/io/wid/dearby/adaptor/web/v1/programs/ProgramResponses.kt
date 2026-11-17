package io.wid.dearby.adaptor.web.v1.programs

import com.fasterxml.jackson.annotation.JsonUnwrapped
import io.wid.dearby.adaptor.web.v1.organization.OrganizationSummaryResponse
import io.wid.dearby.adaptor.web.v1.tags.TagResponse
import io.wid.dearby.application.organization.OrganizationDetail
import io.wid.dearby.application.program.ActivityCounts
import io.wid.dearby.application.program.HostType
import io.wid.dearby.application.program.ProgramGroupPage
import io.wid.dearby.application.program.ProgramHost
import io.wid.dearby.application.program.ProgramPage
import io.wid.dearby.application.program.ProgramView
import io.wid.dearby.domain.program.ProgramImage
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.program.ProgramMode
import io.wid.dearby.domain.program.ProgramVisibility
import java.time.LocalDate
import java.time.OffsetDateTime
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
    val organization: ProgramOrganizationResponse?, // 사용자가 연 프로그램이면 null(#117). 여는 쪽은 host로 그린다
    val activityCounts: ActivityCountsResponse,
    val latestActivityDate: LocalDate?,
    val host: ProgramHostResponse?, // 여는 쪽(#117). 연 사람이 탈퇴했거나 프로필이 없으면 null(공개 조회에는 그런 프로그램이 없다)
    val visibility: ProgramVisibility,
    val hiddenAt: OffsetDateTime?, // 운영자가 숨긴 시각. 공개 조회에는 숨긴 프로그램이 없고, 운영자 · 운영하는 사람과 내 활동 · 프로필에 담은 사람이 값을 본다
    val recommendedFor: List<String>,
    val goodToKnow: List<String>,
    val takeaways: List<String>,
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
                organization = programView.organization?.let(ProgramOrganizationResponse::from),
                activityCounts = ActivityCountsResponse.from(programView.activityStats.counts),
                latestActivityDate = programView.activityStats.latestActivityDate,
                host = programView.host?.let(ProgramHostResponse::from),
                visibility = visibility,
                hiddenAt = hiddenAt,
                recommendedFor = intro.recommendedFor,
                goodToKnow = intro.goodToKnow,
                takeaways = intro.takeaways,
            )
        }
    }
}

// 프로그램 한 건 조회(GET /v1/programs/{id})의 응답: 프로그램에 팔로워 수와 내가 팔로우했는지(비로그인이면 null)를 더한다
// (docs/api/follow.md). 목록 · 활동 안의 프로그램 · 만들기 · 고치기 응답에는 붙이지 않는다
data class ProgramPageResponse(
    @get:JsonUnwrapped val program: ProgramResponse,
    val followerCount: Int,
    val following: Boolean?,
)

// 여는 쪽(docs/api/program.md "여는 쪽(host)")
data class ProgramHostResponse(
    val type: HostType,
    val id: UUID?,
    val name: String,
    val logoUrl: String?,
    val brandColor: String?,
    val initial: String,
    val handle: String?,
) {
    companion object {
        fun from(host: ProgramHost) =
            ProgramHostResponse(host.type, host.id, host.name, host.logoUrl, host.brandColor, host.initial, host.handle)
    }
}

// 프로그램을 여는 조직: 조직 요약 다섯 칸에 상위 조직 사슬(최상위부터 바로 위 상위 조직까지, 최상위 조직이면 빈 목록)을 더한다(#97).
// kind · homepageDomain은 요약의 썸네일 칸이고 ancestors 뒤에 더했다(#176). region은 주소에서 계산한 지역이다(#212, 요약과 같다)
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
    val autoIconUrl: String?,
    val region: String?,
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
                autoIconUrl = autoIconUrl,
                region = organization.attributes.address?.region,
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

// 조직 · 지역 · 분야별 목록 응답(#97, #106). totalCount는 그 범위의 프로그램 수, activityCounts는 그 프로그램들 전체의 활동
// 개수 합이다(쪽의 합이 아니다. 지역은 그 시 · 도의 활동만). 시안 ⑦ · ⑦-R · ⑦-F 개수 줄 "n 프로그램 · n 모집 중" = totalCount · open
data class ProgramGroupListResponse(
    val items: List<ProgramResponse>,
    val totalCount: Int,
    val activityCounts: ActivityCountsResponse,
) {
    companion object {
        fun from(programGroupPage: ProgramGroupPage) = with(programGroupPage) {
            ProgramGroupListResponse(
                page.programs.map(ProgramResponse::from),
                page.totalCount,
                ActivityCountsResponse.from(activityCounts),
            )
        }
    }
}
