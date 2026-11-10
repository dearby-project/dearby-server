package io.wid.dearby.adaptor.sociallink.github

import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.client.RestClientResponseException

// GitHub REST API를 부르는 이 패키지의 클라이언트들이 함께 쓰는 값
internal object GitHubApi {
    // GitHub API는 User-Agent가 없는 요청을 받지 않는다. 앱 이름을 쓴다
    const val USER_AGENT = "dearby-server"

    // REST API 버전. 빼면 2022-11-28(2028-03-10 지원 종료)로 처리되어 지금 버전을 적는다
    const val VERSION_HEADER = "X-GitHub-Api-Version"
    const val VERSION = "2026-03-10"
    val JSON: MediaType = MediaType.parseMediaType("application/vnd.github+json")

    private const val RATE_LIMIT_REMAINING = "x-ratelimit-remaining"
    private val RATE_LIMIT_STATUSES = setOf(HttpStatus.FORBIDDEN.value(), HttpStatus.TOO_MANY_REQUESTS.value())

    // 한도에 걸리면 GitHub는 403이나 429를 주고 x-ratelimit-remaining이 0이거나(1차 한도) retry-after가 있다(2차 한도)
    fun rateLimited(e: RestClientResponseException): Boolean {
        val headers = e.responseHeaders
        return e.statusCode.value() in RATE_LIMIT_STATUSES &&
            (headers?.getFirst(RATE_LIMIT_REMAINING) == "0" || headers?.getFirst(HttpHeaders.RETRY_AFTER) != null)
    }
}
