package io.wid.dearby.adaptor.web.v1.timetables

import io.wid.dearby.application.timetable.TimetableService
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 활동의 시간표(docs/api/timetable.md). 활동 주소 아래에 두지만 다른 도메인이라 timetable 쪽이 받는다
@RestController
@RequestMapping("/v1/activities/{activityId}/timetable")
class TimetableController(private val timetableService: TimetableService) {

    // 시간표 전부("전체" 보기). 토큰 없이 부른다. 접속 링크는 호스트와 그 항목의 대상인 확정된 참가자에게만 실린다. 없는 활동 404
    @PermitAll
    @GetMapping
    fun get(@PathVariable activityId: UUID, user: User?) =
        TimetableResponse.from(timetableService.get(activityId, user))

    // 시간표를 통째로 바꾼다(기본 보기와 항목). 운영자나 activity.edit. 200과 바꾼 시간표. 본문에 없는 항목은 지워진다
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping
    fun replace(@PathVariable activityId: UUID, @Valid @RequestBody request: TimetableRequest, user: User) =
        TimetableResponse.from(timetableService.replace(user, activityId, request.toDraft()))
}
