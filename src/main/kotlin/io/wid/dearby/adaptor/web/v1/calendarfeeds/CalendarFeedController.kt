package io.wid.dearby.adaptor.web.v1.calendarfeeds

import io.wid.dearby.application.calendar.CalendarFeedAddress
import io.wid.dearby.application.calendar.CalendarFeedService
import io.wid.dearby.domain.calendar.IcsCalendar
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime

// 캘린더 내보내기의 구독 주소(docs/api/calendar-feed.md, #105). 내 주소 보기 · 새로 만들기는 로그인 필요(@RolesAllowed USER)이고,
// 캘린더 파일은 캘린더 앱이 로그인 없이 가져간다(@PermitAll): 주소에 든 토큰이 그 회원을 가리킨다.
// 캘린더 앱은 주소 하나만 받으므로 토큰이 경로에 든다(README "주소"의 "기록에 남기지 않을 값은 주소에 넣지 않는다"의 예외).
// 그래서 이 컨트롤러와 서비스는 토큰을 로그에 남기지 않는다
@RestController
@RequestMapping("/v1/calendar-feeds")
class CalendarFeedController(private val calendarFeedService: CalendarFeedService) {

    // 내 구독 주소. 처음 부르면 만든다
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/me")
    fun get(user: User) = CalendarFeedResponse.from(calendarFeedService.address(user.id))

    // 주소를 새로 만든다. 200과 새 주소. 이전 주소는 바로 404가 된다
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/me")
    fun regenerate(user: User) = CalendarFeedResponse.from(calendarFeedService.regenerate(user.id))

    // 캘린더 파일(text/calendar). 주소에 개인 일정이 걸려 있어 중간 캐시에 남기지 않고 검색에 걸리지 않게 한다
    @PermitAll
    @GetMapping("/{token}.ics")
    fun ics(@PathVariable token: String): ResponseEntity<String> = ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_TYPE, IcsCalendar.CONTENT_TYPE)
        .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"dearby.ics\"")
        .header("X-Robots-Tag", "noindex")
        .cacheControl(CacheControl.noStore())
        .body(calendarFeedService.ics(token))
}

// url: 캘린더 앱에 넣는 주소(https). webcalUrl: 같은 주소를 webcal://로 적은 것(누르면 기기의 캘린더 앱이 구독 창을 연다).
// createdAt: 지금 주소를 만든 시각
data class CalendarFeedResponse(val url: String, val webcalUrl: String, val createdAt: OffsetDateTime) {
    companion object {
        fun from(address: CalendarFeedAddress) =
            CalendarFeedResponse(address.url, address.url.replaceFirst(SCHEME, "webcal://"), address.createdAt)

        private val SCHEME = Regex("^https?://")
    }
}
