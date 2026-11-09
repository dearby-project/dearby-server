package io.wid.dearby.domain.notification

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import java.time.OffsetDateTime

// 알림 받을 기기 하나의 FCM 등록 토큰(docs/api/notification.md). 등록은 상태를 바꾸는 일이 아니라 덮어쓰기라 메서드가 없다:
// application이 새로 만들어 넘기면 저장소가 토큰으로 찾아 덮어쓴다(같은 토큰이면 id는 그대로, 사용자·플랫폼·등록 시각은 새 값).
// 토큰 모양은 FCM이 문서로 정해 두지 않아 길이와 공백만 본다. 토큰은 로그·예외 메시지에 넣지 않는다
data class PushToken(
    val id: PushTokenId,
    val token: String,
    val userId: UserId,
    val platform: DevicePlatform,
    val registeredAt: OffsetDateTime, // 클라이언트가 마지막으로 올린 시각
) {
    init {
        if (token.isEmpty() || token.length > MAX_TOKEN_LENGTH || token.any(Char::isWhitespace)) {
            throw InvalidInputException("기기 토큰이 올바르지 않습니다", "Push token empty, too long or has whitespace")
        }
    }

    companion object {
        const val MAX_TOKEN_LENGTH = 1024 // push_tokens.token과 같다
    }
}
