package io.wid.dearby.adaptor.web.v1.recruitmentalerts

import io.wid.dearby.application.recruitmentalert.RecruitmentAlertService
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// "열리면 알림"(docs/api/discover.md "열리면 알림"). 활동 id로 가리키는 내 알림이다(README "주소": 다른 자원의 id로 가리키는 자기 자원).
// 로그인 필요. 호스트가 보는 개수는 활동 주소 아래에 둔다
@RestController
@RequestMapping("/v1")
class RecruitmentAlertController(private val recruitmentAlertService: RecruitmentAlertService) {

    // 내가 그 활동에 알림을 걸었는지. 없는 활동이어도 false다
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/recruitment-alerts/{activityId}")
    fun get(@PathVariable activityId: UUID, user: User) =
        RecruitmentAlertResponse(activityId, activityId in recruitmentAlertService.alerted(user.id, listOf(activityId)))

    // 건다. 200(이미 걸었어도). 없는 활동 404, 모집 예정이 아니면 409 RECRUITMENT_NOT_UPCOMING
    @RolesAllowed(UserRole.Name.USER)
    @PutMapping("/recruitment-alerts/{activityId}")
    fun set(@PathVariable activityId: UUID, user: User): RecruitmentAlertResponse {
        recruitmentAlertService.set(user, activityId)
        return RecruitmentAlertResponse(activityId, true)
    }

    // 푼다. 걸지 않았어도 204
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/recruitment-alerts/{activityId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun unset(@PathVariable activityId: UUID, user: User) = recruitmentAlertService.unset(user.id, activityId)

    // 그 활동에 알림을 건 회원 수(호스트용). 운영자이거나 activity.edit이 있어야 한다. 누가 걸었는지는 주지 않는다
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @GetMapping("/activities/{activityId}/recruitment-alerts")
    fun count(@PathVariable activityId: UUID, user: User) =
        RecruitmentAlertCountResponse(recruitmentAlertService.count(user, activityId))
}

data class RecruitmentAlertResponse(val activityId: UUID, val alerted: Boolean)

data class RecruitmentAlertCountResponse(val count: Int)
