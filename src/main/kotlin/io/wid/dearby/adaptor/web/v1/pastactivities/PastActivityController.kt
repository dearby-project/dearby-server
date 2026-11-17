package io.wid.dearby.adaptor.web.v1.pastactivities

import io.wid.dearby.adaptor.web.v1.activities.ActivitySummaryResponse
import io.wid.dearby.adaptor.web.v1.myactivities.MyActivityResponse
import io.wid.dearby.adaptor.web.v1.myactivities.OrganizationRefResponse
import io.wid.dearby.application.pastactivity.NewActivityDraft
import io.wid.dearby.application.pastactivity.PastActivityService
import io.wid.dearby.application.pastactivity.PastActivityView
import io.wid.dearby.domain.pastactivity.PastActivityDraft
import io.wid.dearby.domain.pastactivity.PastActivityRequestStatus
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.time.YearMonth
import java.util.UUID

// 목록에 없는 지난 활동의 등록 요청(docs/api/participation.md "지난 활동 추가"). 회원은 자기 요청만 다루고(적으면 곧바로 개인 기록),
// 운영자는 요청을 대기 순으로 보고 수집한 활동으로 만들거나 이미 있는 활동에 잇거나 반려한다
@RestController
@RequestMapping("/v1/past-activity-requests")
class PastActivityController(private val pastActivityService: PastActivityService) {

    // 201과 개인 기록(내 활동 한 줄과 같은 모양, kind PERSONAL)
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun request(@Valid @RequestBody request: PastActivityRequestBody, user: User) =
        MyActivityResponse.from(pastActivityService.request(user, request.toDraft()))

    // 내 요청 전부(이어진 것 · 반려된 것 포함), 최근에 적은 순
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/me")
    fun mine(user: User): PastActivityListResponse {
        val items = pastActivityService.mine(user).map(PastActivityResponse::from)
        return PastActivityListResponse(items, items.size)
    }

    // 고치기(이어지지 않은 내 요청만). 200과 개인 기록
    @RolesAllowed(UserRole.Name.USER)
    @PutMapping("/{id}")
    fun edit(@PathVariable id: UUID, @Valid @RequestBody request: PastActivityRequestBody, user: User) =
        MyActivityResponse.from(pastActivityService.edit(user, id, request.toDraft()))

    // 지우기. 204(없어도 204). 이어진 요청을 지워도 그 활동의 참가 기록은 남는다
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable id: UUID, user: User) = pastActivityService.delete(user, id)

    // 운영자: 요청 목록(먼저 적은 순, status로 거른다. 빼면 모두)
    @RolesAllowed(UserRole.Name.ADMIN)
    @GetMapping
    fun list(
        @RequestParam("status", required = false) status: PastActivityRequestStatus?,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
    ): PastActivityListResponse {
        val result = pastActivityService.list(status, page, size)
        return PastActivityListResponse(result.items.map(PastActivityResponse::from), result.totalCount)
    }

    // 운영자: 요청들을 이미 있는 활동에 잇는다. 200과 이은 요청들
    @RolesAllowed(UserRole.Name.ADMIN)
    @PostMapping("/links")
    fun link(@Valid @RequestBody request: PastActivityLinkRequest, user: User): PastActivityListResponse {
        val items = pastActivityService.link(
            user,
            request.requestIds,
            request.activityId,
        ).map(PastActivityResponse::from)
        return PastActivityListResponse(items, items.size)
    }

    // 운영자: 요청으로 수집한 활동을 새로 만들고 요청들을 잇는다. 201과 만든 활동 · 이은 요청들
    @RolesAllowed(UserRole.Name.ADMIN)
    @PostMapping("/activities")
    @ResponseStatus(HttpStatus.CREATED)
    fun createActivity(@Valid @RequestBody request: PastActivityCreateRequest, user: User): CreatedActivityResponse {
        val created = pastActivityService.createAndLink(
            user,
            request.requestIds,
            NewActivityDraft(
                request.programId,
                request.organizationId,
                request.programName,
                request.name,
                request.kind,
                request.from,
                request.to,
                request.url,
            ),
        )
        return CreatedActivityResponse(
            ActivitySummaryResponse.from(created.activity),
            created.requests.map(PastActivityResponse::from),
        )
    }

    // 운영자: 반려(개인 기록으로 남는다). 200과 그 요청
    @RolesAllowed(UserRole.Name.ADMIN)
    @PutMapping("/{id}/rejection")
    fun reject(@PathVariable id: UUID, @RequestBody(required = false) request: PastActivityRejectRequest?, user: User) =
        PastActivityResponse.from(pastActivityService.reject(user, id, request?.reason))
}

// 회원이 적는 값. 조직은 organizationId(고른 조직)나 organizationName(자유 글) 가운데 하나. from · to는 yyyy-MM(to는 빼면 아직 하는 중)
data class PastActivityRequestBody(
    val name: String,
    val organizationId: UUID? = null,
    val organizationName: String? = null,
    val kind: ProgramKind,
    val from: YearMonth,
    val to: YearMonth? = null,
    val url: String? = null,
    val completed: Boolean = false,
) {
    fun toDraft() = PastActivityDraft(name, organizationId, organizationName, kind, from, to, url, completed)
}

data class PastActivityLinkRequest(@field:Size(min = 1, max = 100) val requestIds: List<UUID>, val activityId: UUID)

// 새 활동을 만들 때 바꿀 값(비우면 첫 요청의 값). programId를 주면 그 프로그램(시리즈)에 활동을 더하고, 아니면 organizationId의 프로그램을 함께 만든다
data class PastActivityCreateRequest(
    @field:Size(min = 1, max = 100) val requestIds: List<UUID>,
    val programId: UUID? = null,
    val organizationId: UUID? = null,
    val programName: String? = null,
    val name: String? = null,
    val kind: ProgramKind? = null,
    val from: YearMonth? = null,
    val to: YearMonth? = null,
    val url: String? = null,
)

data class PastActivityRejectRequest(val reason: String? = null)

// 요청 한 줄. activity는 이은 활동의 요약(이어졌고 활동이 남아 있을 때), requester는 운영자 응답에만(내 요청 목록은 null)
data class PastActivityResponse(
    val id: UUID,
    val name: String,
    val organization: OrganizationRefResponse?,
    val organizationName: String,
    val kind: ProgramKind,
    val from: YearMonth,
    val to: YearMonth?,
    val url: String?,
    val completed: Boolean,
    val status: PastActivityRequestStatus,
    val activityId: UUID?,
    val activity: ActivitySummaryResponse?,
    val reason: String?,
    val createdAt: OffsetDateTime,
    val decidedAt: OffsetDateTime?,
    val requester: PastActivityRequesterResponse?,
) {
    companion object {
        fun from(view: PastActivityView) = with(view.request) {
            PastActivityResponse(
                id = id,
                name = name,
                organization = view.organization?.let { OrganizationRefResponse(it.id, it.name) },
                organizationName = organizationName,
                kind = kind,
                from = from,
                to = to,
                url = url,
                completed = completed,
                status = status,
                activityId = activityId,
                activity = view.activity?.let { ActivitySummaryResponse.from(it) },
                reason = reason,
                createdAt = createdAt,
                decidedAt = decidedAt,
                requester = view.requester?.let { PastActivityRequesterResponse(userId, it.handle, it.name) },
            )
        }
    }
}

// 요청한 회원: 계정 id와 지금 프로필의 핸들 · 닉네임
data class PastActivityRequesterResponse(val id: UUID, val handle: String?, val name: String?)

data class PastActivityListResponse(val items: List<PastActivityResponse>, val totalCount: Int)

data class CreatedActivityResponse(val activity: ActivitySummaryResponse, val requests: List<PastActivityResponse>)
