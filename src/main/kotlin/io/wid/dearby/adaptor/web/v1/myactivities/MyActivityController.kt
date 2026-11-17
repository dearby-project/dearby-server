package io.wid.dearby.adaptor.web.v1.myactivities

import io.wid.dearby.application.participation.AttendanceService
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.participation.ParticipationSort
import io.wid.dearby.application.recommendation.RecommendationSignalService
import io.wid.dearby.application.team.TeamService
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.participation.ParticipationStatus
import io.wid.dearby.domain.participation.SaveType
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

// 참가 기록과 단계 기록(docs/api/participation.md, #104). 로그인 필요(@RolesAllowed USER). 모든 경로가 토큰의 사용자 자신의 기록만
// 다루고 주소에 사용자 id가 없다: 참가 기록은 활동 id로(/my-activities/{activityId}), 단계 기록은 일정 id로(/stage-records/{scheduleId})
// 가리키고 서버가 토큰의 사용자로 찾는다(README "주소"의 자기 자원 방식). 프로필의 활동 섹션은 프로필 주소 아래에 두지만
// 내 활동이 프로필을 참조하지 않아 이 컨트롤러가 받는다
@RestController
@RequestMapping("/v1")
class MyActivityController(
    private val participationService: ParticipationService,
    private val teamService: TeamService,
    private val recommendationSignalService: RecommendationSignalService,
    private val attendanceService: AttendanceService,
) {

    // 내 활동 목록(지원함·찜). status(여럿은 쉼표)로 거르고 from·to(yyyy-MM-dd, 둘 다 포함)로 참여 이력의 날짜를 거른다.
    // sort는 DATE(기본, 참여 이력)나 STATUS(홈의 내 활동 묶음). page·size는 다른 목록과 같다. 빈 값(status=, 쉼표만)은 없는 것으로 본다
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/my-activities")
    fun list(
        @RequestParam("status", required = false) status: List<ParticipationStatus?>?,
        @RequestParam("from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam("to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
        @RequestParam("sort", defaultValue = "DATE") sort: ParticipationSort,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
        user: User,
    ): MyActivityListResponse {
        if (from != null && to != null && to < from) throw InvalidInputException("요청 값이 올바르지 않습니다: to")
        val dates = if (from == null && to == null) null else (from ?: LocalDate.MIN)..(to ?: LocalDate.MAX)
        return MyActivityListResponse.from(
            participationService.list(user.id, status.orEmpty().filterNotNull(), dates, sort, page, size),
        )
    }

    // 그 활동에 대한 내 기록(캘린더에만 넣은 것 포함). 담지 않았으면 404 MY_ACTIVITY_NOT_FOUND
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/my-activities/{activityId}")
    fun get(@PathVariable("activityId") activityId: UUID, user: User) =
        MyActivityResponse.from(participationService.get(user.id, activityId))

    // 담기·담은 방식 바꾸기·구분 바꾸기(전체 바꾸기). 200과 내 기록. 없는 활동 404, 이 활동의 항목이 아닌 trackIds 400.
    // 담으면 맞춤 대기열의 "신청 취소" 신호(REMOVE)를 지우고, 찜이면 "관심 없어요"(DISMISS)도 지운다(docs/api/recommendation.md "신호").
    // 찜은 PUT /v1/bookmarks/{activityId}와 같은 찜이다(docs/api/participation.md "찜")
    @RolesAllowed(UserRole.Name.USER)
    @PutMapping("/my-activities/{activityId}")
    fun save(
        @PathVariable("activityId") activityId: UUID,
        @Valid @RequestBody request: MyActivityRequest,
        user: User,
    ): MyActivityResponse {
        val saved = participationService.save(user.id, activityId, request.saveType, request.trackIds)
        recommendationSignalService.saved(user.id, activityId, request.saveType)
        return MyActivityResponse.from(saved)
    }

    // 내 활동에서 빼기·캘린더 연동 해제. 204(담지 않았어도 204). 고른 구분과 단계 기록도 함께 지워진다.
    // 지운 것이 신청(지원함)이었으면 맞춤 대기열에 "신청 취소" 신호(REMOVE)를 남긴다(docs/api/recommendation.md "신호").
    // 찜 · 캘린더에만을 지울 때는 남기지 않는다(찜 취소는 관심이 사라질 뿐 부정 신호가 아니다)
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/my-activities/{activityId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun remove(@PathVariable("activityId") activityId: UUID, user: User) {
        // 팀으로 지원한 팀원의 취소는 팀에서 나가는 것이다(docs/api/team.md "지원한 뒤의 변경"): 팀장은 넘긴 뒤에야 나간다
        val applied = participationService.find(user.id, activityId)?.participation?.saveType == SaveType.APPLIED
        val removed =
            teamService.cancelMine(user, activityId) != null || participationService.remove(user.id, activityId)
        if (removed && applied) recommendationSignalService.removed(user.id, activityId)
    }

    // 본인 기록의 수료(수집한 활동, docs/api/participation.md "수료"). 200과 내 활동
    @RolesAllowed(UserRole.Name.USER)
    @PutMapping("/my-activities/{activityId}/completion")
    fun complete(@PathVariable("activityId") activityId: UUID, user: User) =
        MyActivityResponse.from(participationService.setSelfCompleted(user.id, activityId, true))

    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/my-activities/{activityId}/completion")
    fun uncomplete(@PathVariable("activityId") activityId: UUID, user: User) =
        MyActivityResponse.from(participationService.setSelfCompleted(user.id, activityId, false))

    // "참여했어요"(지난 활동 추가, docs/api/participation.md "지난 활동 추가"): 끝난 활동 · 지난 기수도 참가 확정으로 담는다.
    // 수집한 활동은 본인 기록의 참가 확정 · 수료, 호스트가 연 활동은 호스트에게 참여 확인 요청. 200과 내 활동.
    // 담기와 같이 맞춤 대기열의 "신청 취소" 신호를 지운다
    @RolesAllowed(UserRole.Name.USER)
    @PutMapping("/my-activities/{activityId}/attendance")
    fun attend(
        @PathVariable("activityId") activityId: UUID,
        @Valid @RequestBody(required = false) request: AttendanceRequest?,
        user: User,
    ): MyActivityResponse {
        val attended = attendanceService.attend(user, activityId, request?.trackIds, request?.completed ?: false)
        recommendationSignalService.saved(user.id, activityId, SaveType.APPLIED)
        return MyActivityResponse.from(attended)
    }

    // "참여했어요"를 거둔다(수집한 활동). 참가 확정과 수료 본인 기록을 지우고 지원함은 남긴다. 200과 내 활동
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/my-activities/{activityId}/attendance")
    fun unattend(@PathVariable("activityId") activityId: UUID, user: User) =
        MyActivityResponse.from(participationService.unattend(user.id, activityId))

    // 선발 단계의 결과를 남기거나 바꾼다(사용자가 스스로 남기는 기록). 200과 그 활동의 내 기록
    @RolesAllowed(UserRole.Name.USER)
    @PutMapping("/stage-records/{scheduleId}")
    fun record(@PathVariable("scheduleId") scheduleId: UUID, @RequestBody request: StageRecordRequest, user: User) =
        MyActivityResponse.from(participationService.record(user.id, scheduleId, request.statusOptionId))

    // 그 단계의 기록을 지워 대기로 되돌린다(탈락 뒤의 되돌리기). 기록이 없어도 200과 그 활동의 내 기록
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/stage-records/{scheduleId}")
    fun clearRecord(@PathVariable("scheduleId") scheduleId: UUID, user: User) =
        MyActivityResponse.from(participationService.clearRecord(user.id, scheduleId))

    // 프로필의 활동 섹션(시안 ㉗-a): 참여 중과 지난 활동. 주인만 본다
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/profiles/me/activities")
    fun profileActivities(user: User) = ProfileActivitiesResponse.from(participationService.profileActivities(user.id))
}

// 담기 본문. saveType은 꼭 넣는다(빠졌거나 모르는 값이면 읽을 수 없는 본문 400). trackIds는 빼면 빈 목록이다(고른 구분 없음).
// 묶음마다 하나까지라 활동의 묶음 수(5)를 넘을 수 없다
data class MyActivityRequest(
    val saveType: SaveType,
    @field:Size(max = Activity.MAX_TRACK_GROUP_COUNT) val trackIds: List<UUID> = emptyList(),
)

// "참여했어요" 본문(생략 가능). completed는 수료했는지(빼면 false, 이벤트에 true면 409 NOT_PROGRAM), trackIds는 고른 구분(빼면 그대로)
data class AttendanceRequest(
    val completed: Boolean? = null,
    @field:Size(max = Activity.MAX_TRACK_GROUP_COUNT) val trackIds: List<UUID>? = null,
)

// 단계 기록 본문: 그 일정의 상태 선택지 id
data class StageRecordRequest(val statusOptionId: UUID)
