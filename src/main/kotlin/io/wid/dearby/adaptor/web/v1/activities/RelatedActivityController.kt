package io.wid.dearby.adaptor.web.v1.activities

import io.wid.dearby.application.relatedactivity.RelatedActivityService
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.relatedactivity.RelatedEligibility
import io.wid.dearby.domain.relatedactivity.RelatedTarget
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 관련 활동(docs/api/activity.md "관련 활동"). 활동 본문(PUT /v1/activities/{id})과 따로 둔다: 그 칸을 모르는 관리 화면의 고치기가 지우지 않게
@RestController
@RequestMapping("/v1")
class RelatedActivityController(private val relatedActivityService: RelatedActivityService) {

    // 이 활동이 고른 관련 활동. 없거나 대상이 열리지 않으면 204
    @PermitAll
    @GetMapping("/activities/{id}/related")
    fun get(@PathVariable("id") id: UUID, user: User?): ResponseEntity<RelatedActivityResponse> =
        relatedActivityService.of(id, user)?.let { ResponseEntity.ok(RelatedActivityResponse.from(it)) }
            ?: ResponseEntity.noContent().build()

    // 고르기 · 바꾸기(activity.edit). activityId와 programId 가운데 하나
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/activities/{id}/related")
    fun set(
        @PathVariable("id") id: UUID,
        @RequestBody request: RelatedActivityRequest,
        user: User,
    ): RelatedActivityResponse {
        val target = when {
            request.activityId != null && request.programId == null -> RelatedTarget.OfActivity(request.activityId)
            request.programId != null && request.activityId == null -> RelatedTarget.OfSeries(request.programId)
            else -> throw InvalidInputException("요청 값이 올바르지 않습니다: target")
        }
        return RelatedActivityResponse.from(
            relatedActivityService.set(user, id, target, request.eligibility ?: RelatedEligibility.NONE),
        )
    }

    // 연결 끊기: 고른 활동의 activity.edit, 또는 가리킨 활동의 activity.edit · 시리즈의 program.edit
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @DeleteMapping("/activities/{id}/related")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable("id") id: UUID, user: User) = relatedActivityService.remove(user, id)

    // 이 활동이나 이 활동의 시리즈를 관련 활동으로 고른 활동들
    @PermitAll
    @GetMapping("/activities/{id}/related-activities")
    fun pointingToActivity(@PathVariable("id") id: UUID, user: User?): PointingActivityListResponse {
        val items = relatedActivityService.pointingToActivity(id, user).map(PointingActivityResponse::from)
        return PointingActivityListResponse(items, items.size)
    }

    // 이 시리즈(프로그램)를 관련 활동으로 고른 활동들
    @PermitAll
    @GetMapping("/programs/{id}/related-activities")
    fun pointingToSeries(@PathVariable("id") id: UUID, user: User?): PointingActivityListResponse {
        val items = relatedActivityService.pointingToSeries(id, user).map(PointingActivityResponse::from)
        return PointingActivityListResponse(items, items.size)
    }
}

// 고를 대상: activityId(회차 하나)와 programId(시리즈) 가운데 하나. eligibility는 빼면 NONE이고 지금은 NONE만 받는다
data class RelatedActivityRequest(
    val activityId: UUID? = null,
    val programId: UUID? = null,
    val eligibility: RelatedEligibility? = null,
)
