package io.wid.dearby.adaptor.web.v1.bookmarks

import io.wid.dearby.adaptor.web.v1.activities.ActivitySummaryResponse
import io.wid.dearby.adaptor.web.v1.discover.DiscoverQueueFieldResponse
import io.wid.dearby.adaptor.web.v1.programs.ProgramResponse
import io.wid.dearby.application.participation.BookmarkPage
import io.wid.dearby.application.participation.BookmarkService
import io.wid.dearby.application.recommendation.RecommendationSignalService
import io.wid.dearby.domain.participation.SaveType
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.UUID

// 찜(docs/api/participation.md "찜", 2026-11-17 사용자 결정 "찜과 관심 있어요를 하나로"). 로그인 필요. 토큰의 사용자 자신의 찜만 다룬다.
// 주소는 팔로우(PUT /v1/program-follows/{id}, GET /v1/follows/me)와 같은 모양이다. 찜은 참가 기록의 BOOKMARKED이고
// 맞춤 대기열은 찜을 관심 신호로 읽는다. 찜하면 맞춤 대기열의 "관심 없어요" · "신청 취소" 신호를 지운다
@RestController
@RequestMapping("/v1/bookmarks")
class BookmarkController(
    private val bookmarkService: BookmarkService,
    private val recommendationSignalService: RecommendationSignalService,
) {

    // 찜하기. 204(이미 찜이어도). 지원함으로 담은 활동 409 ALREADY_APPLIED, 없는 활동 404
    @RolesAllowed(UserRole.Name.USER)
    @PutMapping("/{activityId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun bookmark(@PathVariable("activityId") activityId: UUID, user: User) {
        bookmarkService.bookmark(user, activityId)
        recommendationSignalService.saved(user.id, activityId, SaveType.BOOKMARKED)
    }

    // 찜 취소. 204(찜이 아니어도. 지원함 · 캘린더에만은 그대로 둔다)
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/{activityId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun unbookmark(@PathVariable("activityId") activityId: UUID, user: User) {
        bookmarkService.unbookmark(user.id, activityId)
    }

    // 찜한 활동 한 쪽: size는 1~100(기본 20), cursor는 앞 쪽의 nextCursor
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/me")
    fun list(
        @RequestParam("size", defaultValue = "20") size: Int,
        @RequestParam("cursor", required = false) cursor: String?,
        user: User,
    ) = BookmarkListResponse.from(bookmarkService.page(user.id, size, cursor))
}

// 찜한 활동 하나: 맞춤 대기열 항목과 같은 activity · program · fields에 찜한 때(bookmarkedAt)
data class BookmarkResponse(
    val activity: ActivitySummaryResponse,
    val program: ProgramResponse,
    val fields: List<DiscoverQueueFieldResponse>,
    val bookmarkedAt: OffsetDateTime,
)

// nextCursor가 null이면 마지막 쪽이다. totalCount는 보이는 찜한 활동의 전체 수
data class BookmarkListResponse(val items: List<BookmarkResponse>, val nextCursor: String?, val totalCount: Int) {
    companion object {
        fun from(page: BookmarkPage) = BookmarkListResponse(
            page.items.map { item ->
                BookmarkResponse(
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
