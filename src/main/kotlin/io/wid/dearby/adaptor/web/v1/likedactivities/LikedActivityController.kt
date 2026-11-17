package io.wid.dearby.adaptor.web.v1.likedactivities

import io.wid.dearby.adaptor.web.v1.activities.ActivitySummaryResponse
import io.wid.dearby.adaptor.web.v1.discover.DiscoverQueueFieldResponse
import io.wid.dearby.adaptor.web.v1.programs.ProgramResponse
import io.wid.dearby.application.participation.BookmarkPage
import io.wid.dearby.application.participation.BookmarkService
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime

// 옛 길(docs/api/participation.md "찜" › "옛 길"): 예전 "관심 표시한 활동". 관심 있어요를 찜으로 합쳐(V80) 찜한 활동(GET /v1/bookmarks/me)을
// 예전 모양(likedAt)으로 준다. 지금 배포된 클라이언트가 죽지 않게 남겼고 새 화면은 쓰지 않는다
@RestController
@RequestMapping("/v1/me/liked-activities")
class LikedActivityController(private val bookmarkService: BookmarkService) {

    // 한 쪽: size는 1~100(기본 20), cursor는 앞 쪽의 nextCursor
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping
    fun list(
        @RequestParam("size", defaultValue = "20") size: Int,
        @RequestParam("cursor", required = false) cursor: String?,
        user: User,
    ) = LikedActivityListResponse.from(bookmarkService.page(user.id, size, cursor))
}

// 찜한 활동 하나의 옛 모양: 찜한 때를 likedAt으로
data class LikedActivityResponse(
    val activity: ActivitySummaryResponse,
    val program: ProgramResponse,
    val fields: List<DiscoverQueueFieldResponse>,
    val likedAt: OffsetDateTime,
)

// nextCursor가 null이면 마지막 쪽이다. totalCount는 보이는 찜한 활동의 전체 수
data class LikedActivityListResponse(
    val items: List<LikedActivityResponse>,
    val nextCursor: String?,
    val totalCount: Int,
) {
    companion object {
        fun from(page: BookmarkPage) = LikedActivityListResponse(
            page.items.map { item ->
                LikedActivityResponse(
                    ActivitySummaryResponse.from(item.activity),
                    ProgramResponse.from(item.activity.program),
                    item.activity.program.tags.map { DiscoverQueueFieldResponse(it.id, it.name) },
                    item.bookmarkedAt,
                )
            },
            page.nextCursor,
            page.totalCount,
        )
    }
}
