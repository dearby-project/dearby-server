package io.wid.dearby.adaptor.applink

import io.wid.dearby.application.project.required.AppLinkResolver
import io.wid.dearby.application.project.required.ConsoleItem
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.project.AppLinkType
import io.wid.dearby.domain.project.AppListing
import io.wid.dearby.domain.project.AppSource
import io.wid.dearby.domain.project.RelatedApp
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.time.OffsetDateTime

// App Store 링크(docs/api/project.md "관련 앱"). 주소의 앱 번호와 나라(스토어프런트)로 Apple의 공개 조회(iTunes lookup, 인증 없음)를 불러
// 이름(trackName)·아이콘 주소(artworkUrl512, 없으면 artworkUrl100)·개발자(artistName)를 채운다. 공개 조회는 출시된 앱만 찾으므로 찾으면 출시다.
// 찾지 못한 앱(출시 전·다른 나라 전용)은 null이고 사용자가 넣은 이름으로 저장한다(2026-11-09 사용자 결정, #26).
// 나라를 넘기지 않으면 미국 스토어 기준이라 한국에만 낸 앱을 찾지 못한다. 주소에 나라가 없으면 kr로 찾는다.
// 응답은 JSON이지만 Content-Type이 text/javascript라 문자열로 받아 읽는다. 시간 제한은 spring.http.clients.
// 응답 본문은 로그에 남기지 않는다(상태 코드와 예외 종류만)
@Component
@EnableConfigurationProperties(AppStoreProperties::class)
class AppStoreLinkResolver(appStoreProperties: AppStoreProperties, restClientBuilder: RestClient.Builder) :
    AppLinkResolver {

    override val appLinkType = AppLinkType.APP_STORE

    private val logger = LoggerFactory.getLogger(javaClass)
    private val restClient = restClientBuilder.baseUrl(appStoreProperties.lookupUrl).build()
    private val jsonMapper = JsonMapper.builder().build()

    // https://apps.apple.com/kr/app/moa/id6451234567?l=en → https://apps.apple.com/kr/app/id6451234567 (나라가 없으면 /app/id…)
    override fun normalize(uri: URI): String {
        val appPath = appPath(uri)
        return storeUrl(appPath.appId, appPath.country)
    }

    // iOS 앱(kind software)만 찾는다. Mac 앱(mac-software)은 찾지 못한 것으로 본다
    override fun lookup(url: String): AppListing? {
        val appPath = appPath(URI(url))
        val country = appPath.country ?: DEFAULT_COUNTRY
        val app = results(fetch(appPath.appId, country)).firstOrNull { it.text("kind") == IOS_APP_KIND } ?: return null
        val name = app.text("trackName") ?: throw unavailable("App Store lookup result without trackName")
        return AppListing(
            name = name.take(RelatedApp.MAX_NAME_LENGTH),
            iconUrl = (app.text("artworkUrl512") ?: app.text("artworkUrl100"))
                ?.takeIf { it.length <= RelatedApp.MAX_URL_LENGTH },
            developer = app.text("artistName")?.take(RelatedApp.MAX_NAME_LENGTH),
            released = true,
            // releaseDate는 처음 출시한 시각이다(지금 버전의 출시일은 currentVersionReleaseDate로 따로 온다). 읽을 수 없으면 비운다
            firstReleasedAt = app.text("releaseDate")?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() },
        )
    }

    // App Store Connect 목록의 키는 앱 번호다. 나라가 붙은 주소도 같은 앱이다
    override fun consoleItem(url: String) = ConsoleItem(AppSource.APP_STORE_CONNECT, appPath(URI(url)).appId)

    private fun appPath(uri: URI): AppPath {
        val match = APP_PATH.matchEntire(uri.path.orEmpty())
            ?: throw InvalidInputException("App Store 주소에 앱 번호(id)가 없습니다", "App Store URL without app id")
        return AppPath(match.groupValues[1].lowercase().ifEmpty { null }, match.groupValues[2])
    }

    // 2xx가 아니거나(속도 제한 등) 시간 초과·연결 실패면 502
    private fun fetch(appId: String, country: String): String = try {
        restClient.get()
            .uri { it.queryParam("id", appId).queryParam("country", country).build() }
            .retrieve()
            .body(String::class.java)
            ?: throw unavailable("App Store lookup response empty")
    } catch (e: RestClientResponseException) {
        logger.warn("App Store lookup failed: status {}", e.statusCode.value())
        throw unavailable("App Store lookup failed: ${e.statusCode.value()}", e)
    } catch (e: RestClientException) {
        logger.warn("App Store lookup failed: {}", e.javaClass.simpleName)
        throw unavailable("App Store lookup failed: ${e.javaClass.simpleName}", e)
    }

    private fun results(body: String): JsonNode {
        val results = try {
            jsonMapper.readTree(body).path("results")
        } catch (e: JacksonException) {
            throw unavailable("App Store lookup response unreadable", e)
        }
        if (!results.isArray) throw unavailable("App Store lookup response without results")
        return results
    }

    private fun unavailable(logMessage: String, cause: Throwable? = null) =
        UpstreamFailedException("App Store 정보를 지금 가져올 수 없습니다. 잠시 뒤 다시 시도해 주세요", logMessage, cause)

    private fun JsonNode.text(field: String): String? =
        path(field).takeIf { it.isString }?.stringValue()?.trim()?.ifEmpty { null }

    // 주소의 나라(두 글자 소문자, 없으면 null)와 앱 번호
    private data class AppPath(val country: String?, val appId: String)

    companion object {
        private const val STORE_URL = "https://apps.apple.com"
        private const val DEFAULT_COUNTRY = "kr"
        private const val IOS_APP_KIND = "software"

        // /{나라}/app/{이름}/id{번호}. 나라와 이름은 없을 수 있다(apps.apple.com/app/id…, itunes.apple.com/kr/app/…/id…)
        private val APP_PATH = Regex("^/(?:([A-Za-z]{2})/)?app/(?:[^/]+/)?id(\\d{1,15})/?$")

        // 앱 번호(APP_PATH의 번호와 같은 모양)
        val APP_ID = Regex("^\\d{1,15}$")

        // 저장하는 모양의 스토어 주소. App Store Connect에서 불러온 앱(AppStoreConnectClient)도 같은 주소를 쓴다(나라 없이)
        fun storeUrl(appId: String, country: String? = null) =
            STORE_URL + country?.let { "/$it" }.orEmpty() + "/app/id" + appId
    }
}
