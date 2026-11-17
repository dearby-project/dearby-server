package io.wid.dearby.adaptor.web.v1.teams

import io.wid.dearby.adaptor.web.v1.myactivities.MyActivityResponse
import io.wid.dearby.application.team.TeamRecordResult
import io.wid.dearby.application.team.TeamRecordService
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 수집한 활동의 팀 기록(docs/api/team.md "수집한 활동의 팀"): 팀장이 지원함 · 단계 결과를 남기면 지금 팀원 모두의 본인 기록에도 남는다
@RestController
@RequestMapping("/v1/teams/{teamId}")
@RolesAllowed(UserRole.Name.USER)
class TeamRecordController(private val teamRecordService: TeamRecordService) {

    // 팀의 지원함(내 활동 담기의 지원함과 같다). trackIds는 팀원 모두에게 같이 간다
    @PutMapping("/record")
    fun apply(
        @PathVariable teamId: UUID,
        @Valid @RequestBody(required = false) request: TeamRecordRequest?,
        user: User,
    ) = TeamRecordResponse.from(teamRecordService.apply(user, teamId, request?.trackIds.orEmpty()))

    // 팀의 단계 결과(내 단계 기록과 같은 본문에 일정 id)
    @PutMapping("/stage-records")
    fun record(@PathVariable teamId: UUID, @RequestBody request: TeamStageRecordRequest, user: User) =
        TeamRecordResponse.from(teamRecordService.record(user, teamId, request.scheduleId, request.statusOptionId))

    @DeleteMapping("/stage-records")
    fun clear(@PathVariable teamId: UUID, @RequestParam("scheduleId") scheduleId: UUID, user: User) =
        TeamRecordResponse.from(teamRecordService.clearRecord(user, teamId, scheduleId))
}

data class TeamRecordRequest(@field:Size(max = 5) val trackIds: List<UUID> = emptyList())

data class TeamStageRecordRequest(val scheduleId: UUID, val statusOptionId: UUID)

// myActivity는 팀장 자신의 내 활동, appliedUserIds는 남긴 사람(팀장 포함), skippedUserIds는 남길 수 없어 건너뛴 팀원
data class TeamRecordResponse(
    val myActivity: MyActivityResponse,
    val appliedUserIds: List<UUID>,
    val skippedUserIds: List<UUID>,
) {
    companion object {
        fun from(result: TeamRecordResult) = TeamRecordResponse(
            MyActivityResponse.from(result.mine),
            result.appliedUserIds,
            result.skippedUserIds,
        )
    }
}
