package io.wid.dearby.domain.calendar

import io.wid.dearby.domain.UserId
import java.time.OffsetDateTime
import java.util.UUID

typealias CalendarFeedId = UUID

// 회원의 캘린더 구독 주소 하나(docs/api/calendar-feed.md "구독 주소", #105). 회원마다 하나이고 주소에 든 토큰은 저장하지 않는다:
// 토큰은 id에서 나오고(application의 CalendarFeedTokens) 여기에는 그 해시만 든다. 새로 만들면 id · 해시 · 만든 시각이 모두 바뀌어
// 이전 주소는 더 맞지 않는다. id와 시각은 application이 정한다
data class CalendarFeed(
    val userId: UserId,
    val id: CalendarFeedId,
    val tokenHash: String, // 토큰의 SHA-256(hex)
    val createdAt: OffsetDateTime,
)
