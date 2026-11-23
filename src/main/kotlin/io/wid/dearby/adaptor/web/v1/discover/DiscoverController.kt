package io.wid.dearby.adaptor.web.v1.discover

import com.fasterxml.jackson.annotation.JsonUnwrapped
import io.wid.dearby.adaptor.web.v1.activities.ActivityLocationParams
import io.wid.dearby.adaptor.web.v1.activities.ActivitySummaryResponse
import io.wid.dearby.adaptor.web.v1.organization.OrganizationSummaryResponse
import io.wid.dearby.adaptor.web.v1.programs.ProgramResponse
import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.application.recommendation.DiscoverQueue
import io.wid.dearby.application.recommendation.DiscoverQueueService
import io.wid.dearby.application.recruitmentalert.RecruitmentAlertService
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

// 발견 탭과 홈의 "지금 모집 중"(docs/api/discover.md, 계약 "발견"). 모두 토큰 없이 부른다(@PermitAll). 토큰이 있으면 줄마다
// 내가 "열리면 알림"을 걸었는지를 함께 준다. 분야 칩은 GET /v1/fields?recruiting=true, 이름 검색은 활동 · 프로그램 · 조직 목록의 q다.
// 맞춤 대기열(/queue)만 로그인이 필요하다(docs/api/recommendation.md)
@RestController
@RequestMapping("/v1/discover")
class DiscoverController(
    private val activityService: ActivityService,
    private val programService: ProgramService,
    private val recruitmentAlertService: RecruitmentAlertService,
    private val discoverQueueService: DiscoverQueueService,
    private val activityLocationParams: ActivityLocationParams,
) {

    // 오늘의 맞춤 대기열: 오늘 묶음이 없으면 프로필과 활동 기록으로 size개(시리즈, 1~30, 기본 10)를 골라 만들고, 있으면 같은 순서로 준다.
    // 카드 하나가 시리즈 하나다. 점수는 주지 않고 고른 이유만 준다
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/queue")
    fun queue(@RequestParam("size", defaultValue = "10") size: Int, user: User) =
        queueResponse(user, discoverQueueService.today(user, size))

    // 더 받기(다음 묶음): size개(시리즈, 1~30, 기본 10)까지 오늘 묶음 뒤에 붙여 묶음 전체를 준다. 새 시리즈가 모자라면 받은 시리즈를 다시 넣는다
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/queue/refill")
    fun refill(@RequestParam("size", defaultValue = "10") size: Int, user: User) =
        queueResponse(user, discoverQueueService.refill(user, size))

    // 카드마다 내가 대표 활동에 "열리면 알림"을 걸었는지를 함께 준다(모집 예정 카드의 단추)
    private fun queueResponse(user: User, queue: DiscoverQueue) = DiscoverQueueResponse.from(
        queue,
        recruitmentAlertService.alerted(user.id, queue.items.map { it.activity.activity.id }),
    )

    // 공개 프로그램마다 대표 회차 한 줄. 모집 중(마감이 가까운 순)에 이어 모집 예정(시작이 가까운 순), 이어서 지난 시리즈(가장 최근 기수가
    // 최근인 순, 줄의 recruitmentStatus가 CLOSED, 2026-11-24). recruitmentStatus(OPEN · UPCOMING · CLOSED)로 한 묶음만,
    // fieldId로 그 분야만. cursor는 앞 쪽의 nextCursor. size는 1~100(기본 20).
    // 위치 거르기 · 거리 순(near · nearOrganizationId · radiusKm · region · online · sort, 지역 색인)은 공개 목록과 같다
    @PermitAll
    @GetMapping("/activities")
    fun activities(
        @RequestParam("recruitmentStatus", required = false) recruitmentStatus: RecruitmentStatus?,
        @RequestParam("fieldId", required = false) fieldId: UUID?,
        @RequestParam("size", defaultValue = "20") size: Int,
        @RequestParam("cursor", required = false) cursor: String?,
        @RequestParam("near", required = false) near: String?,
        @RequestParam("nearOrganizationId", required = false) nearOrganizationId: UUID?,
        @RequestParam("radiusKm", required = false) radiusKm: Double?,
        @RequestParam("region", required = false) region: List<String>?,
        @RequestParam("online", required = false) online: Boolean?,
        @RequestParam("sort", required = false) sort: String?,
        user: User?,
    ): DiscoverListResponse {
        val location = activityLocationParams.filter(near, nearOrganizationId, radiusKm, region, online, sort)
        val page = activityService.discover(recruitmentStatus, fieldId, size, cursor, location)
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

// 맞춤 대기열의 한 장(시리즈 하나, 2026-11-23): 대표 활동(공개 목록의 항목과 같은 칸), 그 시리즈(프로그램) 요약(activity.program과 같은 값),
// 분야 덜 보기에 보낼 분야, 고른 이유, 내가 대표 활동을 찜했는지(bookmarked. liked는 옛 길로 남긴 같은 값), 이 자리에 넣은 뒤 그 시리즈에
// 반응을 남겼는지(이어 보기는 처음 seen이 false인 카드부터), 내가 대표 활동에 "열리면 알림"을 걸었는지(recruitmentAlert), 그 시리즈를
// 팔로우했는지(programFollowed), 그 시리즈의 후보 활동 수(activityCount). 모집 상태는 activity.recruitmentStatus
data class DiscoverQueueItemResponse(
    val activity: ActivitySummaryResponse,
    val program: ProgramResponse,
    val fields: List<DiscoverQueueFieldResponse>,
    val reasons: List<String>,
    val bookmarked: Boolean,
    val liked: Boolean,
    val seen: Boolean,
    val recruitmentAlert: Boolean,
    val programFollowed: Boolean,
    val activityCount: Int,
)

data class DiscoverQueueFieldResponse(val id: UUID, val name: String)

// 오늘(서울)의 묶음. totalCount는 items의 수, seen은 그 가운데 오늘 반응한 수. personalized가 false면 프로필과 기록이 비어 모집 상태 순이다
data class DiscoverQueueResponse(
    val date: LocalDate,
    val items: List<DiscoverQueueItemResponse>,
    val totalCount: Int,
    val seen: Int,
    val personalized: Boolean,
) {
    companion object {
        fun from(queue: DiscoverQueue, alerted: Set<ActivityId>) = DiscoverQueueResponse(
            queue.date,
            queue.items.map { item ->
                DiscoverQueueItemResponse(
                    ActivitySummaryResponse.from(item.activity),
                    ProgramResponse.from(item.activity.program),
                    item.fields.map { DiscoverQueueFieldResponse(it.id, it.name) },
                    item.reasons,
                    item.bookmarked,
                    item.bookmarked,
                    item.seen,
                    item.activity.activity.id in alerted,
                    item.programFollowed,
                    item.activityCount,
                )
            },
            queue.items.size,
            queue.seen,
            queue.personalized,
        )
    }
}
