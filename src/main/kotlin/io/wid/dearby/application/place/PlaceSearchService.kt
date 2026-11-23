package io.wid.dearby.application.place

import io.wid.dearby.application.place.required.PlaceCandidate
import io.wid.dearby.application.place.required.PlaceDirectory
import io.wid.dearby.application.place.required.PlaceSearch
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import org.springframework.stereotype.Service
import java.text.Normalizer
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

// 장소 검색(docs/api/place.md, D-48): 호스트 · 운영자가 장소를 적을 때 부른다. 키는 서버에만 있고 바깥 제공자는 PlaceDirectory가 고른다.
// 프로그램은 로그인한 누구나 열 수 있어(호스트가 되는 데 따로 자격이 없다) 로그인한 사용자 모두가 부를 수 있고, 대신 사용자마다
// 1분에 REQUESTS_PER_WINDOW번까지만 받는다(검색 · 역지오코딩을 함께 센다). 서버 한 대라 메모리로 센다(다시 뜨면 비워진다)
@Service
class PlaceSearchService(private val placeDirectory: PlaceDirectory) {

    private val requests = ConcurrentHashMap<UserId, ArrayDeque<Long>>()

    /**
     * 검색어로 찾은 장소 후보.
     * @throws InvalidInputException 검색어가 2~80자가 아니거나 size가 1~10이 아닐 때
     * @throws TooManyRequestsException 1분 요청 수를 넘었을 때(PLACE_SEARCH_RATE_LIMITED)
     * @throws UpstreamFailedException 모든 제공자가 실패했을 때
     */
    @Throws(InvalidInputException::class, TooManyRequestsException::class, UpstreamFailedException::class)
    fun search(userId: UserId, query: String, size: Int): PlaceSearch {
        val cleaned = Normalizer.normalize(query, Normalizer.Form.NFC).trim().replace(WHITESPACE, " ")
        if (cleaned.length !in QUERY_LENGTHS) throw InvalidInputException("요청 값이 올바르지 않습니다: q")
        if (size !in SIZES) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        count(userId)
        return placeDirectory.search(cleaned, size)
    }

    /**
     * 지도에서 찍은 점의 주소. 주소가 없는 곳이면 null.
     * @throws InvalidInputException 좌표가 범위 밖일 때
     * @throws TooManyRequestsException 1분 요청 수를 넘었을 때
     * @throws UpstreamFailedException 제공자가 실패했을 때
     */
    @Throws(InvalidInputException::class, TooManyRequestsException::class, UpstreamFailedException::class)
    fun reverse(userId: UserId, lat: Double, lng: Double): PlaceCandidate? {
        if (lat !in LATITUDES || lng !in LONGITUDES) throw InvalidInputException("요청 값이 올바르지 않습니다: lat, lng")
        count(userId)
        return placeDirectory.reverse(lat, lng)
    }

    // 지난 1분 동안의 요청 수를 세고 넘으면 429. 남은 시간은 가장 오래된 요청이 창 밖으로 나갈 때까지다
    private fun count(userId: UserId) {
        val now = System.currentTimeMillis()
        val times = requests.computeIfAbsent(userId) { ArrayDeque() }
        synchronized(times) {
            while (times.isNotEmpty() && times.first() <= now - WINDOW.toMillis()) times.removeFirst()
            if (times.size >= REQUESTS_PER_WINDOW) {
                throw TooManyRequestsException(
                    "장소 검색을 잠시 뒤 다시 해 주세요",
                    "Place search rate limited: $userId",
                    "PLACE_SEARCH_RATE_LIMITED",
                    Duration.ofMillis(times.first() + WINDOW.toMillis() - now),
                )
            }
            times.addLast(now)
        }
    }

    private companion object {
        val QUERY_LENGTHS = 2..80
        val SIZES = 1..10
        val LATITUDES = -90.0..90.0
        val LONGITUDES = -180.0..180.0
        val WINDOW: Duration = Duration.ofMinutes(1)
        const val REQUESTS_PER_WINDOW = 30
        val WHITESPACE = Regex("\\s+")
    }
}
