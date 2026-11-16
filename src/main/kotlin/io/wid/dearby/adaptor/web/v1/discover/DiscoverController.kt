package io.wid.dearby.adaptor.web.v1.discover

import com.fasterxml.jackson.annotation.JsonUnwrapped
import io.wid.dearby.adaptor.web.v1.activities.ActivitySummaryResponse
import io.wid.dearby.adaptor.web.v1.organization.OrganizationSummaryResponse
import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.application.recruitmentalert.RecruitmentAlertService
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.user.User
import jakarta.annotation.security.PermitAll
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 발견 탭과 홈의 "지금 모집 중"(docs/api/discover.md, 계약 "발견"). 모두 토큰 없이 부른다(@PermitAll). 토큰이 있으면 줄마다
// 내가 "열리면 알림"을 걸었는지를 함께 준다. 분야 칩은 GET /v1/fields?recruiting=true, 이름 검색은 활동 · 프로그램 · 조직 목록의 q다
@RestController
@RequestMapping("/v1/discover")
class DiscoverController(
    private val activityService: ActivityService,
    private val programService: ProgramService,
    private val recruitmentAlertService: RecruitmentAlertService,
) {

    // 공개 프로그램마다 대표 회차 한 줄. 모집 중(마감이 가까운 순)에 이어 모집 예정(시작이 가까운 순). recruitmentStatus로 한 묶음만,
    // fieldId로 그 분야만. cursor는 앞 쪽의 nextCursor. size는 1~100(기본 20)
    @PermitAll
    @GetMapping("/activities")
    fun activities(
        @RequestParam("recruitmentStatus", required = false) recruitmentStatus: RecruitmentStatus?,
        @RequestParam("fieldId", required = false) fieldId: UUID?,
        @RequestParam("size", defaultValue = "20") size: Int,
        @RequestParam("cursor", required = false) cursor: String?,
        user: User?,
    ): DiscoverListResponse {
        val page = activityService.discover(recruitmentStatus, fieldId, size, cursor)
        val alerted = user?.let {
            recruitmentAlertService.alerted(it.id, page.activities.map { row -> row.activity.id })
        }
        return DiscoverListResponse(
            page.activities.map {
                DiscoverRowResponse(ActivitySummaryResponse.from(it), alerted?.contains(it.activity.id))
            },
            page.nextCursor,
            page.totalCount,
        )
    }

    // 공개 프로그램의 모집 중이거나 모집 예정인 활동이 있는 조직을 그 활동이 많은 순으로. fieldId로 그 분야만. page · size는 다른 목록과 같다
    @PermitAll
    @GetMapping("/organizations")
    fun organizations(
        @RequestParam("fieldId", required = false) fieldId: UUID?,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
    ): DiscoverOrganizationListResponse {
        val organizations = programService.recruitingOrganizations(fieldId, page, size)
        return DiscoverOrganizationListResponse(
            organizations.organizations.map {
                DiscoverOrganizationResponse(
                    OrganizationSummaryResponse.from(it.organization),
                    it.activityCount,
                    it.programCount,
                )
            },
            organizations.totalCount,
        )
    }
}

// 발견의 한 줄: 대표 회차(공개 목록 GET /v1/activities의 항목과 같은 칸)에 recruitmentAlert를 더한다.
// recruitmentAlert는 내가 그 회차에 "열리면 알림"을 걸었는지이고 토큰 없이 부르면 null이다
data class DiscoverRowResponse(@get:JsonUnwrapped val activity: ActivitySummaryResponse, val recruitmentAlert: Boolean?)

// nextCursor가 null이면 마지막 쪽이다. totalCount는 조건에 맞는 줄(프로그램)의 전체 수
data class DiscoverListResponse(val items: List<DiscoverRowResponse>, val nextCursor: String?, val totalCount: Int)

// 발견의 조직 한 줄: 조직 요약에 모집 중이거나 모집 예정인 공개 활동 수(activityCount)와 그 활동이 딸린 프로그램 수를 더한다
data class DiscoverOrganizationResponse(
    @get:JsonUnwrapped val summary: OrganizationSummaryResponse,
    val activityCount: Int,
    val programCount: Int,
)

data class DiscoverOrganizationListResponse(val items: List<DiscoverOrganizationResponse>, val totalCount: Int)
