package io.wid.dearby.adaptor.sociallink.github

import io.wid.dearby.domain.UserId
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// 가져오기(GitHubAppClient)가 받은 GitHub App 사용자 토큰을 기여 수 세기(GitHubContributionClient, #84)까지 잠깐 쥐는 곳
// (docs/api/profile.md "쥔 토큰"). 서버 메모리에만 두고 DB·로그에 넣지 않는다. 사용자마다 하나다.
// 쥐고 있는 동안은 세기가 여러 번 쓴다(비공개 저장소를 하나 센 뒤 더 골라도 다시 인가받지 않게, 2026-11-10 결정).
// 폐기 요청(DELETE /applications/{client_id}/token)을 보내는 때: 쥔 지 HOLD가 지났을 때(SWEEP마다 점검),
// 같은 사용자가 새로 가져왔을 때(옛 것), 연결한 GitHub 계정이 달라졌을 때, GitHub 연결을 끊을 때, 탈퇴할 때,
// 서버가 내려갈 때(정상 종료만, 모두 합쳐 5초까지. 못 한 것과 죽었을 때는 GitHub에서 8시간 뒤 만료된다).
// 인스턴스가 여럿이면 가져오기를 받은 인스턴스만 쥔다(지금은 하나다)
@Component
class GitHubUserTokens(private val gitHubAppProperties: GitHubAppProperties, restClientBuilder: RestClient.Builder) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val http = restClientBuilder.defaultHeader(HttpHeaders.USER_AGENT, GitHubApi.USER_AGENT).build()
    private val jsonMapper = JsonMapper.builder().build()
    private val held = ConcurrentHashMap<UserId, HeldToken>()

    // 그 사용자의 토큰을 쥔다. 이미 쥔 것이 있으면 옛 것을 폐기한다
    fun hold(userId: UserId, gitHubAccountId: String, accessToken: String) {
        held.put(userId, HeldToken(accessToken, gitHubAccountId, Instant.now() + HOLD))?.let { revoke(it.accessToken) }
    }

    // 그 사용자의 쥔 토큰(계속 쥐고 있다). 없으면 null.
    // 기한이 지났거나 지금 연결한 GitHub 계정의 것이 아니면(끊고 다른 계정을 연결했다) 폐기하고 null
    fun find(userId: UserId, gitHubAccountId: String): String? {
        val heldToken = held[userId] ?: return null
        if (heldToken.expiresAt > Instant.now() && heldToken.gitHubAccountId == gitHubAccountId) {
            return heldToken.accessToken
        }
        if (held.remove(userId, heldToken)) revoke(heldToken.accessToken)
        return null
    }

    // 그 사용자의 쥔 토큰이 있으면 폐기한다(GitHub 연결을 끊을 때, 탈퇴할 때, 가져오는 사이 연결이 바뀌었을 때)
    fun revokeHeld(userId: UserId) {
        held.remove(userId)?.let { revoke(it.accessToken) }
    }

    // 쥔 지 HOLD가 지난 토큰을 폐기한다. 지난 토큰은 find도 주지 않으므로 쓰이는 일은 HOLD까지다
    @Scheduled(fixedDelayString = SWEEP)
    fun revokeExpired() {
        val now = Instant.now()
        held.forEach { (userId, heldToken) ->
            if (heldToken.expiresAt <= now && held.remove(userId, heldToken)) revoke(heldToken.accessToken)
        }
    }

    // 서버가 내려갈 때 쥔 토큰을 모두 폐기한다. 종료를 오래 붙잡지 않게 동시에 보내고 모두 합쳐 SHUTDOWN_REVOKE까지만 기다린다.
    // 그 안에 끝나지 못한 폐기는 포기하고 GitHub의 만료(8시간)에 맡긴다
    @PreDestroy
    fun revokeAll() {
        val accessTokens = held.keys.toList().mapNotNull { held.remove(it)?.accessToken }
        if (accessTokens.isEmpty()) return
        val executor = Executors.newVirtualThreadPerTaskExecutor()
        accessTokens.forEach { executor.execute { revoke(it) } }
        executor.shutdown()
        if (!executor.awaitTermination(SHUTDOWN_REVOKE.toMillis(), TimeUnit.MILLISECONDS)) {
            executor.shutdownNow()
            log.warn("GitHub App token revoke on shutdown: gave up after {}", SHUTDOWN_REVOKE)
        }
    }

    // 토큰을 폐기한다(DELETE /applications/{client_id}/token, 앱 자격의 Basic 인증). 승인(grant)은 지우지 않아 다음 인가는 바로 된다.
    // 폐기가 실패해도 예외를 내지 않는다(토큰은 8시간 뒤 만료된다). 상태 코드만 로그에 남긴다
    fun revoke(accessToken: String) {
        try {
            http.method(HttpMethod.DELETE)
                .uri("${gitHubAppProperties.apiBaseUrl}/applications/{clientId}/token", gitHubAppProperties.clientId)
                .headers {
                    it.setBasicAuth(gitHubAppProperties.clientId.orEmpty(), gitHubAppProperties.clientSecret.orEmpty())
                }
                .header(GitHubApi.VERSION_HEADER, GitHubApi.VERSION)
                .accept(GitHubApi.JSON)
                .contentType(MediaType.APPLICATION_JSON)
                // 문자열로 보내 Content-Length가 붙게 한다(객체로 보내면 본문이 조각 전송된다)
                .body(jsonMapper.writeValueAsString(mapOf("access_token" to accessToken)))
                .retrieve().toBodilessEntity()
        } catch (e: RestClientResponseException) {
            log.warn("GitHub App token revoke failed: status {}", e.statusCode.value())
        } catch (e: RestClientException) {
            log.warn("GitHub App token revoke failed: {}", e.javaClass.simpleName)
        }
    }

    // toString에 토큰이 실리지 않게 data class로 두지 않는다
    private class HeldToken(val accessToken: String, val gitHubAccountId: String, val expiresAt: Instant)

    private companion object {

        // 가져온 뒤 세기까지 토큰을 쥐는 시간. 폼에서 저장소를 고르는 동안이면 된다
        val HOLD: Duration = Duration.ofMinutes(10)

        // 기한이 지난 토큰을 찾아 폐기하는 간격(ISO 8601 기간)
        const val SWEEP = "PT10S"

        // 서버가 내려갈 때 폐기 요청을 모두 합쳐 기다리는 시간
        val SHUTDOWN_REVOKE: Duration = Duration.ofSeconds(5)
    }
}
