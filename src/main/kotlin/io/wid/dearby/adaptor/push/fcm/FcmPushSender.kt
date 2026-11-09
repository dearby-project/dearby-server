package io.wid.dearby.adaptor.push.fcm

import com.google.auth.oauth2.GoogleCredentials
import com.google.auth.oauth2.ServiceAccountCredentials
import io.wid.dearby.application.notification.required.PushMessage
import io.wid.dearby.application.notification.required.PushResult
import io.wid.dearby.application.notification.required.PushSender
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

// Firebase Cloud Messaging HTTP v1 보내기(docs/api/notification.md "보내기"). 서비스 계정 키로 OAuth access token을 받아
// POST /v1/projects/{projectId}/messages:send를 기기마다 한 번 부른다(HTTP v1은 요청 하나에 대상 하나).
// access token은 Google 인증 라이브러리가 만료 전까지 다시 쓴다. 기기 토큰·access token·응답 본문은 로그에 남기지 않는다(상태 코드와 FCM 오류 이름만)
@Component
@EnableConfigurationProperties(FcmProperties::class)
class FcmPushSender(fcmProperties: FcmProperties, restClientBuilder: RestClient.Builder) : PushSender {

    private val log = LoggerFactory.getLogger(javaClass)
    private val http = restClientBuilder.baseUrl(fcmProperties.apiBaseUrl).build()

    // 키 파일은 기동할 때 한 번 읽는다. 경로가 비었거나 읽지 못하면 null이고 알림 경로는 503이다(기동은 막지 않는다)
    private val fcmAccount: FcmAccount? = fcmProperties.serviceAccountPath?.takeIf(String::isNotBlank)?.let(::load)
    private val webLink: String? = fcmProperties.webOrigin?.trim()?.takeIf { it.startsWith("https://") }

    override fun checkEnabled() {
        enabledAccount()
    }

    override fun send(token: String, pushMessage: PushMessage): PushResult {
        val fcmAccount = enabledAccount()
        val accessToken = accessToken(fcmAccount.credentials)
        return try {
            http.post().uri("/v1/projects/{projectId}/messages:send", fcmAccount.projectId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer $accessToken")
                .contentType(MediaType.APPLICATION_JSON)
                .body(mapOf("message" to message(token, pushMessage)))
                .retrieve().toBodilessEntity()
            PushResult.SENT
        } catch (e: RestClientResponseException) {
            failure(e)
        } catch (e: RestClientException) {
            log.warn("FCM send failed: {}", e.javaClass.simpleName)
            PushResult.FAILED
        }
    }

    // 웹이 화면 안 알림(onMessage)과 시스템 알림(서비스 워커가 notification을 자동으로 띄운다)을 모두 그리게 notification과 data를 함께 싣는다.
    // data 값은 문자열만 된다. JSON 이름은 FCM 문서대로 snake_case(fcm_options)다
    private fun message(token: String, pushMessage: PushMessage): Map<String, Any> = buildMap {
        put("token", token)
        put("notification", mapOf("title" to pushMessage.title, "body" to pushMessage.body))
        put("data", mapOf("type" to pushMessage.type))
        webLink?.let { put("webpush", mapOf("fcm_options" to mapOf("link" to it))) }
    }

    // 다시는 쓸 수 없는 토큰만 INVALID_TOKEN이다: UNREGISTERED(404, 앱 삭제·토큰 만료)와, INVALID_ARGUMENT(400) 가운데 틀린 칸이 토큰인 것.
    // INVALID_ARGUMENT는 본문이 틀려도 오므로(FCM manage-tokens 문서) google.rpc.BadRequest의 틀린 칸(message.token)을 보고 가른다.
    // 오류 본문: {"error": {"status", "details": [{"@type": "…FcmError", "errorCode"}, {"@type": "…BadRequest", "fieldViolations": [{"field"}]}]}}
    // (2026-11-09 가짜 토큰으로 실제 호출해 확인). 그 밖(한도 초과·일시 장애·인증 오류·본문 오류)은 FAILED로 두고 토큰은 남긴다
    private fun failure(e: RestClientResponseException): PushResult {
        val details = runCatching { e.getResponseBodyAs(JsonNode::class.java)?.path("error")?.path("details") }
            .getOrNull()?.toList().orEmpty()
        val errorCode = details.firstNotNullOfOrNull { it.path("errorCode").asString(null) }
        val tokenRejected = details.flatMap { it.path("fieldViolations") }.any {
            it.path("field").asString(null) ==
                TOKEN_FIELD
        }
        val invalidToken = errorCode == UNREGISTERED || (errorCode == INVALID_ARGUMENT && tokenRejected)
        if (invalidToken) {
            log.info("FCM rejected token: {}", errorCode)
            return PushResult.INVALID_TOKEN
        }
        log.warn("FCM send failed: status {} errorCode {}", e.statusCode.value(), errorCode)
        return PushResult.FAILED
    }

    private fun enabledAccount(): FcmAccount = fcmAccount ?: throw ServiceUnavailableException(
        "알림을 지금 쓸 수 없습니다",
        "dearby.fcm.service-account-path(FCM_SERVICE_ACCOUNT_PATH) missing or unreadable",
        ServiceUnavailableException.PROVIDER_DISABLED,
    )

    // 만료 전이면 받아 둔 것을 쓰고, 만료가 가까우면 새로 받는다(라이브러리가 잠금으로 한 번만 받는다)
    private fun accessToken(credentials: GoogleCredentials): String {
        val accessToken = try {
            credentials.refreshIfExpired()
            credentials.accessToken
        } catch (e: IOException) {
            log.warn("FCM access token failed: {}", e.javaClass.simpleName)
            throw accessTokenFailed(e.javaClass.simpleName, e)
        }
        return accessToken?.tokenValue ?: throw accessTokenFailed("no token")
    }

    private fun accessTokenFailed(reason: String, cause: Throwable? = null) = UpstreamFailedException(
        "알림을 지금 보낼 수 없습니다. 잠시 뒤 다시 시도해 주세요",
        "FCM access token failed: $reason",
        cause,
    )

    // 서비스 계정 키(type service_account)만 받는다. project_id가 없는 키도 꺼짐으로 둔다
    private fun load(path: String): FcmAccount? {
        val serviceAccount = try {
            Files.newInputStream(Path.of(path)).use(ServiceAccountCredentials::fromStream)
        } catch (e: IOException) {
            log.warn("FCM service account not loaded; notifications disabled: {}", e.javaClass.simpleName)
            return null
        }
        val projectId = serviceAccount.projectId
            ?: return null.also { log.warn("FCM service account without project_id; notifications disabled") }
        return FcmAccount(serviceAccount.createScoped(listOf(SCOPE)), projectId)
    }

    // 보낼 Firebase 프로젝트와 그 서비스 계정의 OAuth 자격 증명
    private class FcmAccount(val credentials: GoogleCredentials, val projectId: String)

    private companion object {
        // FCM 보내기 권한(FCM HTTP v1 문서 "Authorize send requests")
        const val SCOPE = "https://www.googleapis.com/auth/firebase.messaging"

        // FCM 오류 이름(FcmError.errorCode)과 토큰 칸 이름(google.rpc.BadRequest의 fieldViolations[].field)
        const val UNREGISTERED = "UNREGISTERED"
        const val INVALID_ARGUMENT = "INVALID_ARGUMENT"
        const val TOKEN_FIELD = "message.token"
    }
}
