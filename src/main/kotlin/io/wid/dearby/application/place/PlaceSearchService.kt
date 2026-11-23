package io.wid.dearby.application.place

import io.wid.dearby.application.place.required.BuildingId
import io.wid.dearby.application.place.required.PlaceCandidate
import io.wid.dearby.application.place.required.PlaceDetails
import io.wid.dearby.application.place.required.PlaceDirectory
import io.wid.dearby.application.place.required.PlaceFeatures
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
// 1분에 REQUESTS_PER_WINDOW번까지만 받는다(검색 · 자동완성 · 역지오코딩 · 상세주소를 함께 센다). 자동완성은 입력이 멈출 때마다 부르므로
// 30번에서 120번으로 올렸다(같은 질의는 PlaceDirectory가 캐시한다). 서버 한 대라 메모리로 센다(다시 뜨면 비워진다)
@Service
class PlaceSearchService(private val placeDirectory: PlaceDirectory) {

    private val requests = ConcurrentHashMap<UserId, ArrayDeque<Long>>()

    // 자동완성 · 상세주소를 쓸 수 있는지(키가 있는지). 바깥을 부르지 않아 세지 않는다
    fun features(): PlaceFeatures = placeDirectory.features()

    /**
     * 검색어로 찾은 장소 후보. autocomplete면 도로명주소 검색만 부른다(Nominatim으로 넘어가지 않는다).
     * @throws InvalidInputException 검색어가 2~80자가 아니거나 size가 1~10이 아닐 때
     * @throws TooManyRequestsException 1분 요청 수를 넘었을 때(PLACE_SEARCH_RATE_LIMITED)
     * @throws UpstreamFailedException 모든 제공자가 실패했을 때
     */
    @Throws(InvalidInputException::class, TooManyRequestsException::class, UpstreamFailedException::class)
    fun search(userId: UserId, query: String, size: Int, autocomplete: Boolean = false): PlaceSearch {
        val cleaned = Normalizer.normalize(query, Normalizer.Form.NFC).trim().replace(WHITESPACE, " ")
        if (cleaned.length !in QUERY_LENGTHS) throw InvalidInputException("요청 값이 올바르지 않습니다: q")
        if (size !in SIZES) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        count(userId)
        return placeDirectory.search(cleaned, size, autocomplete)
    }

    /**
     * 검색 결과 건물의 상세주소(동 · 층 · 호) 후보. dong이 없으면 동 목록(동이 하나 이하면 층 · 호까지), 있으면 그 동의 층 · 호.
     * @throws InvalidInputException buildingId 형식이 틀리거나 dong이 40자를 넘을 때
     * @throws TooManyRequestsException 1분 요청 수를 넘었을 때
     * @throws UpstreamFailedException 제공자가 실패했을 때
     */
    @Throws(InvalidInputException::class, TooManyRequestsException::class, UpstreamFailedException::class)
    fun details(userId: UserId, buildingId: String, dong: String?): PlaceDetails {
        val id = BuildingId.parse(buildingId) ?: throw InvalidInputException("요청 값이 올바르지 않습니다: buildingId")
        val cleanedDong = dong?.let { Normalizer.normalize(it, Normalizer.Form.NFC).trim() }?.ifEmpty { null }
        if (cleanedDong != null && cleanedDong.length > MAX_DONG_LENGTH) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: dong")
        }
        count(userId)
        return placeDirectory.details(id, cleanedDong)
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
        const val REQUESTS_PER_WINDOW = 120
        const val MAX_DONG_LENGTH = 40
        val WHITESPACE = Regex("\\s+")
    }
}
