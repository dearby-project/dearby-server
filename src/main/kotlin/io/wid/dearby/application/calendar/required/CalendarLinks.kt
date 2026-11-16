package io.wid.dearby.application.calendar.required

import io.wid.dearby.domain.activity.ActivityId

// 캘린더에 싣는 주소를 만든다(서버와 웹의 바깥 주소는 설정이 안다). 구현은 adaptor/web
interface CalendarLinks {

    // 그 토큰의 구독 주소(https, 로컬은 http)
    fun feedUrl(token: String): String

    // 활동 페이지 링크. 웹 주소 설정이 없으면 null(항목에 링크를 넣지 않는다)
    fun activityUrl(activityId: ActivityId): String?
}
