package io.wid.dearby.adaptor.web.v1.calendarfeeds

import io.wid.dearby.application.calendar.CalendarFileService
import io.wid.dearby.application.calendar.IcsFile
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.calendar.IcsCalendar
import io.wid.dearby.domain.user.User
import jakarta.annotation.security.PermitAll
import org.springframework.http.CacheControl
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.nio.charset.StandardCharsets
import java.util.UUID

// 파일로 받기(docs/api/calendar-feed.md "파일로 받기"). 토큰 없이도 받는다(방문자는 한가함, 접속 링크 없음). 토큰이 있고 확정된 참가자면 바쁨
@RestController
@RequestMapping("/v1")
class CalendarFileController(private val calendarFileService: CalendarFileService) {

    @PermitAll
    @GetMapping("/activities/{id}/calendar.ics")
    fun activity(
        @PathVariable("id") id: UUID,
        @RequestParam("trackIds", required = false) trackIds: List<UUID>?,
        user: User?,
    ) = download(calendarFileService.activity(id, tracks(trackIds), user))

    @PermitAll
    @GetMapping("/schedules/{scheduleId}/calendar.ics")
    fun schedule(
        @PathVariable scheduleId: UUID,
        @RequestParam("trackIds", required = false) trackIds: List<UUID>?,
        user: User?,
    ) = download(calendarFileService.schedule(scheduleId, tracks(trackIds), user))

    private fun tracks(trackIds: List<UUID>?): List<UUID> {
        val tracks = trackIds.orEmpty()
        if (tracks.size > MAX_TRACK_IDS) throw InvalidInputException("요청 값이 올바르지 않습니다: trackIds")
        return tracks
    }

    // 내려받기(attachment). 파일 이름은 활동 이름이고 받는 사람마다 내용이 달라 캐시에 남기지 않는다
    private fun download(file: IcsFile): ResponseEntity<String> = ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_TYPE, IcsCalendar.CONTENT_TYPE)
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment().filename("${file.name}.ics", StandardCharsets.UTF_8).build().toString(),
        )
        .cacheControl(CacheControl.noStore())
        .body(file.body)

    private companion object {
        const val MAX_TRACK_IDS = 15
    }
}
