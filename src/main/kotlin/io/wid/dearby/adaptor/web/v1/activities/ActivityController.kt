package io.wid.dearby.adaptor.web.v1.activities

import io.wid.dearby.application.activity.ActivityBrowseFilter
import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.program.ProgramHostType
import io.wid.dearby.application.relatedactivity.RelatedActivityService
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.activity.LinkViewer
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.activity.hidingOtherTracks
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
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
import java.util.UUID

// 활동(docs/api/activity.md). 조회는 토큰 없이(@PermitAll), 만들기·고치기·지우기는 관리자나 권한이 있는 사용자(#136,
// AuthorityService가 판정한다).
// 형식이 틀린 본문은 인가보다 먼저 400이다(@Valid가 핸들러 호출 전에 돈다).
// 프로그램별 목록은 프로그램 주소 아래에 두지만(README "주소") activity가 program을 참조하는 방향이라 이 컨트롤러가 받는다
@RestController
@RequestMapping("/v1")
class ActivityController(
    private val activityService: ActivityService,
    private val relatedActivityService: RelatedActivityService,
    private val participationService: ParticipationService,
    private val activityLocationParams: ActivityLocationParams,
) {

    // 운영자용 조건(#182) includeHiddenPrograms · includeLinkOnlyPrograms · programHost · includeClosed는 하나라도 보내면 운영자만 쓴다
    // (토큰이 없으면 401, ADMIN이 없으면 403). 안 보내면 지금과 같은 공개 목록이다
    // 공개 목록(#97): 모집 상태(OPEN 마감순·UPCOMING 시작순·CLOSED 지난 3년 최근순, 빼면 셋을 이어서)와 프로그램으로 거른다.
    // page·size는 다른 목록과 같다. 모르는 상태·UUID가 아닌 programId는 400, 없는 프로그램 404
    @PermitAll
    @GetMapping("/activities")
    fun browse(
        @RequestParam("recruitmentStatus", required = false) recruitmentStatus: RecruitmentStatus?,
        @RequestParam("programId", required = false) programId: UUID?,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
        @RequestParam("includeHiddenPrograms", required = false) includeHiddenPrograms: Boolean?,
        @RequestParam("includeLinkOnlyPrograms", required = false) includeLinkOnlyPrograms: Boolean?,
        @RequestParam("programHost", required = false) programHost: ProgramHostType?,
        @RequestParam("includeClosed", required = false) includeClosed: Boolean?,
        @RequestParam("q", required = false) query: String?,
        @RequestParam("includeEnded", required = false) includeEnded: Boolean?,
        @RequestParam("near", required = false) near: String?,
        @RequestParam("nearOrganizationId", required = false) nearOrganizationId: UUID?,
        @RequestParam("radiusKm", required = false) radiusKm: Double?,
        @RequestParam("region", required = false) region: List<String>?,
        @RequestParam("online", required = false) online: Boolean?,
        @RequestParam("sort", required = false) sort: String?,
        user: User?,
    ): ActivitySummaryListResponse {
        // 위치 거르기 · 거리 순(지역 색인, docs/api/region-field.md "지역 색인"): 누구나 쓰고 공개 · 운영자용 조건 모두에 더한다
        val location = activityLocationParams.filter(near, nearOrganizationId, radiusKm, region, online, sort)
        // 이름 검색(q)만 보내면 누구나 쓴다(docs/api/discover.md "검색"): 공개 목록을 활동 이름으로 거른다.
        // includeEnded=true(지난 활동 추가, 누구나)면 지난 3년 한도를 풀고 q를 프로그램(시리즈) 이름에서도 찾는다
        if (listOf(includeHiddenPrograms, includeLinkOnlyPrograms, programHost, includeClosed).all { it == null }) {
            val filter = when {
                includeEnded == true -> activityService.endedSearchFilter(query)
                else -> query?.let(activityService::searchFilter) ?: ActivityBrowseFilter.PUBLIC
            }.copy(location = location)
            return ActivitySummaryListResponse.from(
                activityService.browse(recruitmentStatus, programId, page, size, user, filter),
            )
        }
        if (user == null) throw AuthenticationFailedException("로그인이 필요합니다", "Admin activity list without token")
        if (UserRole.ADMIN !in user.roles) {
            throw ForbiddenException("운영자만 쓸 수 있는 조건입니다", "Admin activity list by ${user.id}")
        }
        val filter = activityService.adminFilter(
            includeHiddenPrograms ?: false,
            includeLinkOnlyPrograms ?: false,
            programHost,
            includeClosed ?: (includeEnded == true),
            query,
        ).copy(queryProgramName = includeEnded == true, location = location)
        return ActivitySummaryListResponse.from(
            activityService.browse(recruitmentStatus, programId, page, size, user, filter),
        )
    }

    // 없으면 404, id가 UUID 모양이 아니면 400
    @PermitAll
    @GetMapping("/activities/{id}")
    fun get(@PathVariable("id") id: UUID, user: User?): ActivityResponse {
        // 다른 트랙의 일정 가리기(docs/api/activity.md "트랙 설정"): 확정된 참가자에게는 가린 구분에서 내 트랙의 일정만 싣는다
        val view = activityService.get(id, user).let { view ->
            participationService.hidingFor(user, view.activity)?.let {
                view.copy(activity = view.activity.hidingOtherTracks(it))
            }
                ?: view
        }
        val related = relatedActivityService.of(view, user)
        // 접속 링크는 볼 수 있는 사람에게만 싣는다(docs/api/activity.md "접속 링크 공개"). 고칠 수 있는 사람은 모두 받는다:
        // 편집 화면이 이 응답을 그대로 다시 저장해도 링크가 지워지지 않는다
        val links = participationService.linkViewer(user, view.activity)
        return ActivityResponse.from(view, links, participationService.fullTracks(view.activity))
            .copy(related = related?.let(RelatedActivityResponse::from))
    }

    // 그 프로그램에 딸린 활동을 최근에 만든 순으로. page는 0부터, size는 1~100(기본 20). 범위 밖이면 400, 없는 프로그램 404
    @PermitAll
    @GetMapping("/programs/{id}/activities")
    fun listByProgram(
        @PathVariable("id") programId: UUID,
        @RequestParam("page", defaultValue = "0") page: Int,
        @RequestParam("size", defaultValue = "20") size: Int,
        user: User?,
    ) = ActivityListResponse.from(activityService.listByProgram(programId, page, size, user)) {
        participationService.linkViewer(user, it.activity)
    }

    // 201과 만든 활동. 없는 프로그램 400, 그 프로그램에 같은 이름의 활동이 있으면 409 ACTIVITY_NAME_TAKEN
    // 운영자이거나 그 프로그램에서 activity.create가 있어야 한다(#136, 없으면 403). 운영자가 아닌 사람은 개설자 역할을 받는다
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PostMapping("/activities")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@Valid @RequestBody request: ActivityRequest, user: User) =
        ActivityResponse.from(activityService.create(user, request.toDraft()), LinkViewer.EDITOR)

    // 전체 바꾸기. 만들기의 오류에 더해 없는 활동 404, 이 활동에 없는 일정·선택지 id 400.
    // 운영자이거나 activity.edit이 있어야 하고(#136) 프로그램 옮기기는 운영자만
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/activities/{id}")
    fun update(@PathVariable("id") id: UUID, @Valid @RequestBody request: ActivityRequest, user: User) =
        ActivityResponse.from(activityService.update(user, id, request.toDraft()), LinkViewer.EDITOR)

    // 모집 닫기 · 다시 열기(#117). 200과 활동. 운영자이거나 activity.edit이 있어야 한다. 없는 활동 404
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/activities/{id}/closed")
    fun close(@PathVariable("id") id: UUID, user: User) =
        ActivityResponse.from(activityService.setClosed(user, id, closed = true), LinkViewer.EDITOR)

    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @DeleteMapping("/activities/{id}/closed")
    fun reopen(@PathVariable("id") id: UUID, user: User) =
        ActivityResponse.from(activityService.setClosed(user, id, closed = false), LinkViewer.EDITOR)

    // 소개 글만 바꾸기(docs/api/activity.md "소개"). 통째로 바꾸기라 빠진 칸은 지운다. 200과 활동. 운영자이거나 activity.edit
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/activities/{id}/description")
    fun describe(@PathVariable("id") id: UUID, @Valid @RequestBody request: ActivityDescriptionRequest, user: User) =
        ActivityResponse.from(
            activityService.describe(user, id, request.description, request.descriptionSourceUrl),
            LinkViewer.EDITOR,
        )

    // 트랙 설정(가리기 · 트랙별 정원, docs/api/activity.md "트랙 설정"). 통째로 바꾸기. 200과 활동. 운영자이거나 activity.edit
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/activities/{id}/track-settings")
    fun setTrackSettings(@PathVariable("id") id: UUID, @Valid @RequestBody request: TrackSettingsRequest, user: User) =
        ActivityResponse.from(activityService.setTrackSettings(user, id, request.toSettings()), LinkViewer.EDITOR)

    // 없는 활동 404. 운영자나 개설자만(#136)
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @DeleteMapping("/activities/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable("id") id: UUID, user: User) = activityService.delete(user, id)
}

// 접속 링크 "모두에게 공개"(docs/api/activity.md "접속 링크 공개"). 활동 컨트롤러와 같은 주소 아래에 둔다
@RestController
@RequestMapping("/v1")
class ActivityOnlineLinksController(private val activityService: ActivityService) {

    // 접속 링크 "모두에게 공개" 켜기 · 끄기(docs/api/activity.md "접속 링크 공개"). 200과 활동. 운영자이거나 activity.edit. 없는 활동 404
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/activities/{id}/online-links-public")
    fun publishOnlineLinks(@PathVariable("id") id: UUID, user: User) =
        ActivityResponse.from(activityService.setOnlineLinksPublic(user, id, public = true), LinkViewer.EDITOR)

    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @DeleteMapping("/activities/{id}/online-links-public")
    fun unpublishOnlineLinks(@PathVariable("id") id: UUID, user: User) =
        ActivityResponse.from(activityService.setOnlineLinksPublic(user, id, public = false), LinkViewer.EDITOR)
}
