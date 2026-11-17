package io.wid.dearby.adaptor.web.v1.likedactivities

import io.wid.dearby.adaptor.web.v1.activities.ActivitySummaryResponse
import io.wid.dearby.adaptor.web.v1.discover.DiscoverQueueFieldResponse
import io.wid.dearby.adaptor.web.v1.programs.ProgramResponse
import io.wid.dearby.application.recommendation.LikedActivityPage
import io.wid.dearby.application.recommendation.RecommendationSignalService
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime

// 관심 표시한 활동(docs/api/recommendation.md "관심 표시한 활동", 계약 02 "팔로우"). 로그인 필요. 토큰의 사용자가 "관심 있어요"(LIKE)를
// 남긴 활동을 최근 순으로 준다. 주소는 반응 신호(/v1/me/recommendation-signals)와 같은 /v1/me 아래에 두었다
@RestController
@RequestMapping("/v1/me/liked-activities")
class LikedActivityController(private val recommendationSignalService: RecommendationSignalService) {

    // 한 쪽: size는 1~100(기본 20), cursor는 앞 쪽의 nextCursor
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping
    fun list(
        @RequestParam("size", defaultValue = "20") size: Int,
        @RequestParam("cursor", required = false) cursor: String?,
        user: User,
    ) = LikedActivityListResponse.from(recommendationSignalService.likedActivities(user.id, size, cursor))
}

// 관심 표시한 활동 하나: 대기열 항목과 같은 activity · program · fields에 관심 있어요를 남긴 때(likedAt)
data class LikedActivityResponse(
    val activity: ActivitySummaryResponse,
    val program: ProgramResponse,
    val fields: List<DiscoverQueueFieldResponse>,
    val likedAt: OffsetDateTime,
)

// nextCursor가 null이면 마지막 쪽이다. totalCount는 보이는 관심 표시한 활동의 전체 수
data class LikedActivityListResponse(
    val items: List<LikedActivityResponse>,
    val nextCursor: String?,
    val totalCount: Int,
) {
    companion object {
        fun from(page: LikedActivityPage) = LikedActivityListResponse(
            page.items.map { item ->
                LikedActivityResponse(
                    ActivitySummaryResponse.from(item.activity),
                    ProgramResponse.from(item.activity.program),
                    item.activity.program.tags.map { DiscoverQueueFieldResponse(it.id, it.name) },
                    item.likedAt,
                )
            },
            page.nextCursor,
            page.totalCount,
        )
    }
}
