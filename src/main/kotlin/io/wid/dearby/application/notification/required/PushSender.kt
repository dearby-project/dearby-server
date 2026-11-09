package io.wid.dearby.application.notification.required

import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException

// 기기로 알림 보내기(docs/api/notification.md). 구현은 adaptor/push/fcm(Firebase Cloud Messaging)
interface PushSender {

    /**
     * 알림을 보낼 수 있는 설정인지 본다. 기기 토큰 등록처럼 보내지 않는 경로도 이것으로 꺼짐을 알린다.
     * @throws ServiceUnavailableException 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     */
    @Throws(ServiceUnavailableException::class)
    fun checkEnabled()

    /**
     * 기기 하나에 보낸다. 네트워크 호출이라 트랜잭션 밖에서 부른다. 기기마다의 실패는 결과로 알리고 다시 보내지 않는다.
     * @throws ServiceUnavailableException 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws UpstreamFailedException 보낼 권한(OAuth access token)을 받지 못했을 때. 어느 기기에도 보낼 수 없다
     */
    @Throws(ServiceUnavailableException::class, UpstreamFailedException::class)
    fun send(token: String, pushMessage: PushMessage): PushResult
}

// 알림 하나: 종류(클라이언트가 가르는 이름, 예: TEST)와 보여 줄 제목·본문
data class PushMessage(val type: String, val title: String, val body: String)

enum class PushResult {
    SENT,
    INVALID_TOKEN, // 다시는 쓸 수 없는 토큰(앱 삭제·토큰 만료, 토큰 형식 오류). 지운다
    FAILED, // 그 밖의 실패(일시 장애·한도 초과 등). 토큰은 남긴다
}
