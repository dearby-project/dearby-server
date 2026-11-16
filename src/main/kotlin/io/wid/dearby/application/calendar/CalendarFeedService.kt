package io.wid.dearby.application.calendar

import io.wid.dearby.application.assignment.AssignmentService
import io.wid.dearby.application.calendar.required.CalendarFeedRepository
import io.wid.dearby.application.calendar.required.CalendarFeedTokens
import io.wid.dearby.application.calendar.required.CalendarLinks
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.timetable.TimetableService
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.calendar.AssignmentDeadlines
import io.wid.dearby.domain.calendar.CalendarEntries
import io.wid.dearby.domain.calendar.CalendarFeed
import io.wid.dearby.domain.calendar.IcsCalendar
import io.wid.dearby.domain.program.ProgramMode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.HexFormat
import java.util.UUID

// 캘린더 내보내기의 구독 주소(docs/api/calendar-feed.md, 계약 "캘린더로 내보내기", #105). 기기 캘린더에 직접 쓰지 않고 캘린더 앱이
// 주기적으로 가져가는 주소만 준다. participation을 한 방향으로 부르고(내 참가 기록과 계산한 상태, 고른 구분으로 해석한 일정)
// participation · activity는 이 도메인을 모른다. 무엇을 넣을지는 CalendarEntries, 글로 적기는 IcsCalendar가 한다.
// - 주소는 회원마다 하나이고 처음 볼 때 만든다. 토큰은 저장하지 않는다: id에서 만들고(CalendarFeedTokens) DB에는 해시만 둔다.
// - 새로 만들면 id가 바뀌어 이전 주소는 바로 못 쓴다.
// - 주소의 토큰과 그 주소는 로그에 남기지 않는다
@Service
class CalendarFeedService(
    private val calendarFeedRepository: CalendarFeedRepository,
    private val calendarFeedTokens: CalendarFeedTokens,
    private val calendarLinks: CalendarLinks,
    private val participationService: ParticipationService,
    private val timetableService: TimetableService,
    private val assignmentService: AssignmentService,
) {

    /**
     * 내 구독 주소. 없으면 만든다. 서버의 토큰 키가 바뀌어 저장한 해시가 지금 토큰과 맞지 않으면 해시를 지금 것으로 고친다
     * (보여 주는 주소가 늘 열리게. 이전 주소는 키가 바뀐 때부터 이미 맞지 않는다).
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(AuthenticationFailedException::class)
    @Transactional
    fun address(userId: UserId): CalendarFeedAddress {
        val found = calendarFeedRepository.find(userId)
        if (found == null) {
            calendarFeedRepository.createIfAbsent(newFeed(userId))
            return addressOf(checkNotNull(calendarFeedRepository.find(userId)))
        }
        val token = calendarFeedTokens.tokenOf(found.id)
        if (found.tokenHash != hash(token)) calendarFeedRepository.save(found.copy(tokenHash = hash(token)))
        return CalendarFeedAddress(calendarLinks.feedUrl(token), found.createdAt)
    }

    /**
     * 구독 주소를 새로 만든다. 이전 주소는 바로 못 쓴다(주소를 아는 사람이 더 보지 못하게).
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(AuthenticationFailedException::class)
    @Transactional
    fun regenerate(userId: UserId): CalendarFeedAddress {
        val calendarFeed = newFeed(userId)
        calendarFeedRepository.save(calendarFeed)
        return addressOf(calendarFeed)
    }

    /**
     * 그 토큰의 주소가 내는 캘린더 파일(ics 글). 로그인 없이 부른다: 토큰이 그 회원을 가리킨다.
     * @throws NotFoundException 없는 주소(새로 만들어 못 쓰게 된 주소 포함)이거나 탈퇴한 회원일 때(CALENDAR_FEED_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun ics(token: String): String {
        val userId = token.takeIf { it.length <= MAX_TOKEN_LENGTH }?.let { calendarFeedRepository.findOwner(hash(it)) }
            ?: throw NotFoundException("구독 주소를 찾을 수 없습니다", "Calendar feed not found", "CALENDAR_FEED_NOT_FOUND")
        val now = LocalDateTime.now(IcsCalendar.SEOUL).truncatedTo(ChronoUnit.MINUTES)
        // 먼저 담은 활동부터, 활동 안에서는 일정 순서로(가져갈 때마다 같은 순서)
        val views = participationService.all(userId)
        val myEntries = timetableService.myEntries(userId, views)
        val deadlines = assignmentService.deadlines(views)
        val events = views
            .sortedWith(compareBy({ it.participation.savedAt }, { it.participation.activityId }))
            .flatMap { view ->
                CalendarEntries.of(
                    activity = view.activity.activity,
                    participation = view.participation,
                    state = view.state,
                    event = view.activity.program.program.kind.mode == ProgramMode.EVENT,
                    now = now,
                    pageUrl = calendarLinks.activityUrl(view.participation.activityId),
                    myEntries = myEntries[view.participation.activityId].orEmpty(),
                ) + AssignmentDeadlines.events(
                    view.activity.activity,
                    deadlines[view.participation.activityId].orEmpty(),
                    calendarLinks.activityUrl(view.participation.activityId),
                )
            }
        return IcsCalendar(CALENDAR_NAME, events).write(OffsetDateTime.now(ZoneOffset.UTC))
    }

    private fun newFeed(userId: UserId): CalendarFeed {
        val id = UUID.randomUUID()
        // 시각은 DB가 담는 마이크로초까지만 둔다(새로 만든 응답과 다시 읽은 응답의 createdAt이 같게)
        val createdAt = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS)
        return CalendarFeed(userId, id, hash(calendarFeedTokens.tokenOf(id)), createdAt)
    }

    private fun addressOf(calendarFeed: CalendarFeed) =
        CalendarFeedAddress(calendarLinks.feedUrl(calendarFeedTokens.tokenOf(calendarFeed.id)), calendarFeed.createdAt)

    private fun hash(token: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(StandardCharsets.UTF_8)))

    private companion object {
        const val CALENDAR_NAME = "Dearby"
        const val MAX_TOKEN_LENGTH = 100 // 토큰은 43자다. 터무니없이 긴 값은 해시하지 않고 없는 주소로 본다
    }
}

// 회원에게 보여 줄 구독 주소와 그 주소를 만든 시각
data class CalendarFeedAddress(val url: String, val createdAt: OffsetDateTime)
