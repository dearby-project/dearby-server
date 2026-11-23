package io.wid.dearby.adaptor.web.v1.timetables

import io.wid.dearby.application.timetable.TimetableService
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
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
import java.time.ZoneId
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

    // 내 일정: 공통 항목, 내 구분의 항목, 담은 항목과 고를 것이 남은 시간대(제목 없이 몇 개인지만). 확정된 참가자만(아니면 409 NOT_PARTICIPANT)
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @GetMapping("/mine")
    fun mine(@PathVariable activityId: UUID, user: User) =
        MyActivityTimetableResponse.from(timetableService.mine(user, activityId))

    // 시간표를 통째로 바꾼다(기본 보기와 항목). 운영자나 activity.edit. 200과 바꾼 시간표. 본문에 없는 항목은 지워진다
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping
    fun replace(@PathVariable activityId: UUID, @Valid @RequestBody request: TimetableRequest, user: User) =
        TimetableResponse.from(timetableService.replace(user, activityId, request.toDraft()))
}

// 항목 담기와 빼기(계약 "항목 담기"). 항목 id로 가리키는 자기 자원이다(단계 기록 /v1/stage-records/{scheduleId}와 같은 모양)
@RestController
@RequestMapping("/v1/timetable-picks/{itemId}")
@RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
class TimetablePickController(private val timetableService: TimetableService) {

    // 담는다. 200과 담은 항목 · 겹치는 내 항목 · 같은 시간대여서 대신 뺀 항목. 이미 담았어도 200이다.
    // 없는 항목 404, 확정된 참가자가 아니면 409, 골라 담는 항목이 아니면 400
    @PutMapping
    fun pick(@PathVariable itemId: UUID, user: User) =
        timetableService.pick(user, itemId).let { PickResponse(it.itemId, true, it.overlaps, it.replaced) }

    // 뺀다. 204. 담지 않았어도 204다. restore(쉼표로 이은 항목 id)는 되돌리기: 담기가 대신 뺀 항목을 같이 다시 담는다
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun unpick(@PathVariable itemId: UUID, @RequestParam(required = false) restore: List<UUID>?, user: User) =
        timetableService.unpick(user, itemId, restore.orEmpty())
}

// 내 시간표와 홈의 오늘(계약 "내 시간표" · "홈의 오늘과 내 활동"). 본인만 본다
@RestController
@RequestMapping("/v1/timetables/me")
@RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
class MyTimetableController(private val timetableService: TimetableService) {

    // from부터 to까지(yyyy-MM-dd, 그날 포함, 31일까지) 걸친 칸. 둘 다 빼면 오늘(서울) 하루, to만 빼면 from 하루다
    @GetMapping
    fun days(
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
        user: User,
    ): MyTimetableResponse {
        val first = from ?: LocalDate.now(SEOUL)
        val last = to ?: first
        val blocks = timetableService.days(user, first, last)
        return MyTimetableResponse(first, last, blocks.map { MyBlockResponse.from(it, blocks) })
    }

    // 오늘(서울)의 카드: 진행 중, 곧 시작, 끝남 순. 오늘 걸친 것이 없으면 빈 목록(카드를 두지 않는다)
    @GetMapping("/today")
    fun today(user: User): TodayResponse {
        val cards = timetableService.today(user)
        val blocks = cards.map { it.block }
        return TodayResponse(LocalDate.now(SEOUL), cards.map { TodayCardResponse.from(it, blocks) })
    }

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}
