package io.wid.dearby.application.notification

import io.wid.dearby.application.notification.required.PushMessage
import io.wid.dearby.application.notification.required.PushResult
import io.wid.dearby.application.notification.required.PushSender
import io.wid.dearby.application.notification.required.PushTokenRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.notification.DevicePlatform
import io.wid.dearby.domain.notification.PushToken
import io.wid.dearby.domain.notification.PushTokenId
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 알림(docs/api/notification.md). 2026-11-09 사용자 결정(#53): 웹 알림은 브라우저 알림으로, 보내기는 FCM으로 한다.
// 이번에는 알림 받을 준비(기기 토큰 등록·지우기)와 시험 알림까지다. 알림 종류(새 모집 등)는 그 기능이 생길 때 붙인다.
// 알림은 user와 따로 둔 도메인이고 사용자 id만 참조한다. 탈퇴한 계정의 기기 토큰은 보내기에서 빼고 하루 한 번 지운다(#22).
// @Transactional을 붙이지 않는다: 등록·지우기는 문장 하나이고, 시험 알림은 보내기(네트워크)를 트랜잭션 밖에서 해야 한다
@Service
class NotificationService(private val pushTokenRepository: PushTokenRepository, private val pushSender: PushSender) {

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
        val results = pushTokenRepository.findAllByUser(userId).associateWith { pushSender.send(it.token, TEST) }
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

    // 하루 한 번 정리(#22): 탈퇴한 계정의 기기 토큰을 지운다. 탈퇴한 사이 보내기에서는 이미 빠진다(findAllByUser).
    // 복구하면 앱·웹이 시작할 때 다시 등록한다
    fun removeWithdrawn() {
        log.info("Retention push tokens: deleted {} tokens", pushTokenRepository.deleteOfWithdrawnUsers())
    }

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private companion object {
        val TEST = PushMessage("TEST", "Dearby 시험 알림", "알림을 받을 준비가 됐어요")
    }
}

// 시험 알림 결과: 보낸 기기, 다시는 쓸 수 없어 지운 토큰, 그 밖의 이유로 보내지 못한 기기의 수
data class PushTestResult(val sent: Int, val removed: Int, val failed: Int)
