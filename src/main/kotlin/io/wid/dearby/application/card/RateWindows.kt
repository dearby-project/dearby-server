package io.wid.dearby.application.card

import io.wid.dearby.domain.UserId
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

// 사용자마다 고정 창으로 세는 횟수 제한(UploadService · SocialLinkService · ProjectService와 같은 방식). 서버 메모리에만 세어 다시
// 띄우면 비워지고 인스턴스가 여럿이면 인스턴스마다 따로 센다(지금은 하나다). 지난 창은 맵이 커졌을 때만 치운다.
// 메모리에 세므로 요청의 트랜잭션이 되돌아가도 센 것은 남는다(틀린 코드 넣기를 셀 때 필요하다)
internal class RateWindows(private val limit: Int, private val window: Duration) {

    private val windows = ConcurrentHashMap<UserId, Window>()

    // 한 번 센다. 이번 것까지 limit을 넘었으면 창이 끝날 때까지 남은 시간, 아니면 null
    fun count(userId: UserId): Duration? {
        val now = Instant.now()
        if (windows.size > WINDOWS_TO_KEEP) windows.values.removeIf { it.startedAt + window <= now }
        val counted = windows.compute(userId) { _, current ->
            if (current == null ||
                current.startedAt + window <= now
            ) {
                Window(now, 1)
            } else {
                current.copy(count = current.count + 1)
            }
        }!!
        return remaining(counted, now).takeIf { counted.count > limit }
    }

    // 세지 않고 본다: 이 창에서 이미 limit만큼 셌으면 창이 끝날 때까지 남은 시간, 아니면 null
    fun full(userId: UserId): Duration? {
        val now = Instant.now()
        val current = windows[userId]?.takeIf { it.startedAt + window > now } ?: return null
        return remaining(current, now).takeIf { current.count >= limit }
    }

    private fun remaining(current: Window, now: Instant) = Duration.between(now, current.startedAt + window)

    private data class Window(val startedAt: Instant, val count: Int)

    private companion object {
        const val WINDOWS_TO_KEEP = 10_000
    }
}
