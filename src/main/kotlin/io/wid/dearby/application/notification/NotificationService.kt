package io.wid.dearby.application.notification

import io.wid.dearby.application.notification.required.NotificationRepository
import io.wid.dearby.application.notification.required.NotificationSettingsRepository
import io.wid.dearby.application.notification.required.PushMessage
import io.wid.dearby.application.notification.required.PushResult
import io.wid.dearby.application.notification.required.PushSender
import io.wid.dearby.application.notification.required.PushTokenRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.notification.DevicePlatform
import io.wid.dearby.domain.notification.Notification
import io.wid.dearby.domain.notification.NotificationId
import io.wid.dearby.domain.notification.NotificationSettings
import io.wid.dearby.domain.notification.NotificationSettingsChange
import io.wid.dearby.domain.notification.NotificationType
import io.wid.dearby.domain.notification.PushToken
import io.wid.dearby.domain.notification.PushTokenId
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 알림(docs/api/notification.md). 2026-11-09 사용자 결정(#53): 웹 알림은 브라우저 알림으로, 보내기는 FCM으로 한다.
// 기기 토큰 등록·지우기와 시험 알림(#53), 알림 기록·목록·읽음·설정과 다른 도메인이 부르는 알림 남기기(#110).
// 알림은 user와 따로 둔 도메인이고 사용자 id만 참조한다(누르면 열 활동의 id는 들고만 있다). 다른 도메인을 부르지 않는다.
// 보내기(네트워크)는 트랜잭션 밖에서 한다. 탈퇴한 계정의 기기 토큰은 보내기에서 빼고 하루 한 번 지운다(#22)
@Service
class NotificationService(
    private val pushTokenRepository: PushTokenRepository,
    private val pushSender: PushSender,
    private val notificationRepository: NotificationRepository,
    private val notificationSettingsRepository: NotificationSettingsRepository,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 이 기기의 토큰을 등록한다. 같은 토큰을 다시 올리면 등록 시각만 새로 하고(앱이 시작할 때마다 올려도 된다),
     * 다른 사용자가 등록한 토큰이면 이 사용자에게 옮긴다(같은 기기에서 다른 계정으로 로그인).
     * @return 저장된 기기 토큰(지우기에 쓰는 id)
     * @throws ServiceUnavailableException 알림 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws InvalidInputException 토큰이 비었거나 너무 길거나 공백이 있을 때
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(
        ServiceUnavailableException::class,
        InvalidInputException::class,
        AuthenticationFailedException::class,
    )
    fun register(userId: UserId, token: String, platform: DevicePlatform): PushToken {
        pushSender.checkEnabled()
        return pushTokenRepository.save(PushToken(UUID.randomUUID(), token, userId, platform, now()))
    }

    // 내 기기 토큰 하나를 지운다(로그아웃·알림 끄기). 꺼져 있어도 지운다. 없거나 다른 사용자의 것이어도 조용히 끝낸다
    fun unregister(userId: UserId, pushTokenId: PushTokenId) {
        pushTokenRepository.delete(userId, pushTokenId)
    }

    /**
     * 내 기기 모두에 시험 알림을 보낸다. 기기마다 한 번씩 보내고 실패해도 다시 보내지 않는다.
     * FCM이 다시는 쓸 수 없다고 한 토큰(INVALID_TOKEN)은 지운다. 등록한 기기가 없으면 아무것도 보내지 않는다.
     * @throws ServiceUnavailableException 알림 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws UpstreamFailedException 보낼 권한(OAuth access token)을 받지 못했을 때
     */
    @Throws(ServiceUnavailableException::class, UpstreamFailedException::class)
    fun sendTest(userId: UserId): PushTestResult {
        pushSender.checkEnabled()
        return push(userId) { TEST }
    }

    /**
     * 다른 도메인이 알림 하나를 남긴다(docs/api/notification.md "알림 남기기"). 받는 사람의 목록에 늘 남기고,
     * 그 사람의 설정이 이 종류의 푸시를 끄지 않았으면 기기 모두에 보낸다. 탈퇴했거나 없는 사용자면 아무것도 하지 않는다.
     * 푸시가 꺼져 있거나(FCM 설정 없음) 보내지 못해도 기록은 남고 예외를 던지지 않는다(부른 쪽의 흐름을 깨지 않는다).
     * 트랜잭션 밖에서 부른다: 안에서 부르면 커밋 전에 푸시가 나가고(되돌려지면 없는 알림의 푸시), 보내는 동안 DB 연결을 쥔다.
     * 그래서 트랜잭션 안에서 부르면 바로 실패한다(코드 실수). 한 번만 보내기는 부르는 쪽이 자기 상태로 지킨다
     */
    fun notify(userId: UserId, draft: NotificationDraft) {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) {
            "NotificationService.notify must be called outside a transaction"
        }
        val notification = draft.toNotification(UUID.randomUUID(), userId, now())
        if (!notificationRepository.create(notification)) {
            log.info("Notification skipped: recipient {} withdrawn or missing", userId)
            return
        }
        if (!notificationSettingsRepository.find(userId).pushes(draft.type)) return
        try {
            pushSender.checkEnabled()
            val result = push(userId) { pushMessage(notification, draft, it) }
            log.debug("Notification {} pushed: {}", notification.type, result)
        } catch (e: ServiceUnavailableException) {
            log.debug("Notification push off: {}", e.message)
        } catch (e: UpstreamFailedException) {
            log.warn("Notification push failed: {}", e.message)
        }
    }

    /**
     * 내 알림 목록의 한 쪽(page는 0부터, 최신순)과 내 알림 전체 수.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true)
    fun list(userId: UserId, page: Int, size: Int): NotificationPage {
        if (page < 0) throw InvalidInputException("요청 값이 올바르지 않습니다: page")
        if (size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        val notifications = notificationRepository.findPage(userId, page.toLong() * size, size)
        return NotificationPage(notifications, notificationRepository.count(userId))
    }

    fun countUnread(userId: UserId): Int = notificationRepository.countUnread(userId)

    /**
     * 내 알림 하나를 읽음으로 한다. 이미 읽었으면 그대로다(처음 읽은 시각을 둔다).
     * @throws NotFoundException 없거나 다른 사용자의 알림일 때(있는지 알리지 않는다)
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun markRead(userId: UserId, notificationId: NotificationId) {
        val notification = notificationRepository.findForUpdate(userId, notificationId)
            ?: throw NotFoundException("알림을 찾을 수 없습니다", "Notification not found: $notificationId for $userId")
        val read = notification.read(now())
        if (read != notification) notificationRepository.updateReadAt(read)
    }

    // 내 안 읽은 알림을 모두 읽음으로 한다
    fun markAllRead(userId: UserId) {
        notificationRepository.markAllRead(userId, now())
    }

    fun settings(userId: UserId): NotificationSettings = notificationSettingsRepository.find(userId)

    /**
     * 내 알림 설정에서 준 칸만 바꾼다.
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(AuthenticationFailedException::class)
    fun changeSettings(userId: UserId, change: NotificationSettingsChange): NotificationSettings =
        notificationSettingsRepository.update(userId, change)

    // 하루 한 번 정리(#22): 탈퇴한 계정의 기기 토큰(다음 작업에서, 그 사이 보내기에서는 이미 빠진다), 탈퇴 30일 지난 계정의 알림·설정,
    // 만든 지 90일 지난 알림(#110)을 지운다
    @Transactional
    fun destroyExpired(at: OffsetDateTime) {
        val tokens = pushTokenRepository.deleteOfWithdrawnUsers()
        val withdrawnBefore = at - Retention.WITHDRAWN_CONTENT
        val withdrawn = notificationRepository.deleteOfUsersWithdrawnBefore(withdrawnBefore)
        val settings = notificationSettingsRepository.deleteOfUsersWithdrawnBefore(withdrawnBefore)
        val expired = notificationRepository.deleteCreatedBefore(at - Retention.NOTIFICATION)
        log.info(
            "Retention notifications: deleted {} push tokens, {} notifications and {} settings of withdrawn users, " +
                "{} expired notifications",
            tokens,
            withdrawn,
            settings,
            expired,
        )
    }

    // 기기마다 보내고 다시는 쓸 수 없는 토큰을 지운다. 탈퇴한 계정이면 기기가 없다(findAllByUser)
    private fun push(userId: UserId, pushMessage: (DevicePlatform) -> PushMessage): PushTestResult {
        val results = pushTokenRepository.findAllByUser(userId).associateWith {
            pushSender.send(it.token, it.platform, pushMessage(it.platform))
        }
        results.filterValues {
            it == PushResult.INVALID_TOKEN
        }.keys.forEach { pushTokenRepository.delete(userId, it.id) }
        val counts = results.values.groupingBy { it }.eachCount()
        return PushTestResult(
            sent = counts[PushResult.SENT] ?: 0,
            removed = counts[PushResult.INVALID_TOKEN] ?: 0,
            failed = counts[PushResult.FAILED] ?: 0,
        )
    }

    // 행동 버튼이 있는 종류는 iOS에서 길게 눌러야 버튼이 보여 본문 앞에 "꾹 눌러 "를 붙이고 카테고리를 단다(시안 ㉖-a · ㉖-e).
    // Android는 버튼이 늘 보여 본문 그대로이고 앱이 type으로 버튼을 그린다
    private fun pushMessage(notification: Notification, draft: NotificationDraft, platform: DevicePlatform) =
        PushMessage(
            title = draft.pushTitle,
            body = if (platform == DevicePlatform.IOS && notification.type.pushActions) {
                "꾹 눌러 ${draft.pushBody}"
            } else {
                draft.pushBody
            },
            data = buildMap {
                put("type", notification.type.name)
                put("notificationId", notification.id.toString())
                notification.activityId?.let { put("activityId", it.toString()) }
                putAll(notification.data)
            },
            category = notification.type.name.takeIf { notification.type.pushActions },
        )

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private companion object {
        val TEST = PushMessage("Dearby 시험 알림", "알림을 받을 준비가 됐어요", mapOf("type" to "TEST"))
        const val MAX_PAGE_SIZE = 100
    }
}

// 시험 알림 결과: 보낸 기기, 다시는 쓸 수 없어 지운 토큰, 그 밖의 이유로 보내지 못한 기기의 수
data class PushTestResult(val sent: Int, val removed: Int, val failed: Int)

/**
 * 다른 도메인이 남길 알림 하나(docs/api/notification.md "알림 남기기"). 글은 부르는 쪽이 시안의 문구로 짓는다.
 * subject·message는 목록 한 줄(message는 subject로 시작), pushTitle·pushBody는 시스템 알림이다(목록 글과 다를 수 있다).
 * 푸시 글은 저장하지 않는다
 */
data class NotificationDraft(
    val type: NotificationType,
    val subject: String,
    val message: String,
    val pushTitle: String,
    val pushBody: String,
    val activityId: ActivityId? = null,
    val iconUrl: String? = null,
    val thumbnailUrl: String? = null,
    val data: Map<String, String> = emptyMap(),
) {
    fun toNotification(id: NotificationId, userId: UserId, at: OffsetDateTime) = Notification(
        id = id,
        userId = userId,
        type = type,
        subject = subject,
        message = message,
        iconUrl = iconUrl,
        thumbnailUrl = thumbnailUrl,
        activityId = activityId,
        data = data,
        createdAt = at,
        readAt = null,
    )
}

// 내 알림 목록의 한 쪽과 내 알림 전체 수(쪽과 무관)
data class NotificationPage(val notifications: List<Notification>, val totalCount: Int)
