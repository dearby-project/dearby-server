package io.wid.dearby.application.calendar.required

import io.wid.dearby.domain.calendar.CalendarFeedId

// 구독 주소에 넣는 토큰을 만든다. 같은 id에는 늘 같은 토큰이고, 서버만 가진 키 없이는 id로 토큰을 알 수 없다.
// 토큰을 저장하지 않고도 회원에게 주소를 다시 보여 주려는 것이다. 구현은 adaptor/security
interface CalendarFeedTokens {

    // 주소에 그대로 넣을 수 있는 글자(base64url)로 된 토큰
    fun tokenOf(calendarFeedId: CalendarFeedId): String
}
