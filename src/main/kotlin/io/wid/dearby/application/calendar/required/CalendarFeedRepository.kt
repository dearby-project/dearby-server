package io.wid.dearby.application.calendar.required

import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.calendar.CalendarFeed

// 캘린더 구독 주소 저장소(calendar_feeds). 토큰은 저장하지 않고 해시로만 넣고 찾는다. 구현은 adaptor/persistence
interface CalendarFeedRepository {

    fun find(userId: UserId): CalendarFeed?

    /**
     * 그 회원의 주소가 없을 때만 넣는다. 이미 있으면 그대로 두고 false다(동시에 처음 불러도 하나만 남는다).
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(AuthenticationFailedException::class)
    fun createIfAbsent(calendarFeed: CalendarFeed): Boolean

    /**
     * 그 회원의 주소를 넣거나 통째로 바꾼다(새로 만들기). 바꾸면 이전 주소의 해시가 없어져 이전 주소는 더 찾지 못한다.
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(AuthenticationFailedException::class)
    fun save(calendarFeed: CalendarFeed)

    // 그 해시의 주소를 가진 회원. 없거나 탈퇴한 계정이면 null
    fun findOwner(tokenHash: String): UserId?
}
