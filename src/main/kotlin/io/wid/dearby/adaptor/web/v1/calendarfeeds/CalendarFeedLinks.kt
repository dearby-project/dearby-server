package io.wid.dearby.adaptor.web.v1.calendarfeeds

import io.wid.dearby.application.calendar.required.CalendarLinks
import io.wid.dearby.domain.activity.ActivityId
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.stereotype.Component

// 캘린더에 싣는 주소(application.yaml dearby.calendar). feedOrigin은 캘린더 앱이 이 서버를 부르는 바깥 주소이고 따로 주지 않으면
// JWT_ISSUER(서버 주소)다. webOrigin은 웹 주소(WEB_ORIGIN)이고 비면 항목에 활동 페이지 링크를 넣지 않는다. 끝의 /는 뗀다
@ConfigurationProperties("dearby.calendar")
data class CalendarProperties(val feedOrigin: String, val webOrigin: String? = null)

@Component
@EnableConfigurationProperties(CalendarProperties::class)
class CalendarFeedLinks(calendarProperties: CalendarProperties) : CalendarLinks {

    private val feedOrigin = calendarProperties.feedOrigin.trim().trimEnd('/')
    private val webOrigin = calendarProperties.webOrigin?.trim()?.trimEnd('/')?.ifEmpty { null }

    // CalendarFeedController의 경로와 같아야 한다
    override fun feedUrl(token: String): String = "$feedOrigin/v1/calendar-feeds/$token.ics"

    // 웹의 활동 페이지(dearby-web src/app/activities/[id])
    override fun activityUrl(activityId: ActivityId): String? = webOrigin?.let { "$it/activities/$activityId" }
}
