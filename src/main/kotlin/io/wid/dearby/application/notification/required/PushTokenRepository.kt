package io.wid.dearby.application.notification.required

import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.notification.PushToken
import io.wid.dearby.domain.notification.PushTokenId

// 알림 받을 기기 토큰 저장소. 구현은 adaptor/persistence
interface PushTokenRepository {

    /**
     * 토큰으로 찾아 덮어쓴다: 처음 보는 토큰이면 넣고, 있으면(다른 사용자의 것이어도) 사용자·플랫폼·등록 시각을 바꾼다.
     * id는 처음 넣을 때의 값을 그대로 둔다. 문장 하나라 같은 토큰을 동시에 올려도 행은 하나다.
     * @return 저장된 기기 토큰(있던 토큰이면 그 id)
     * @throws AuthenticationFailedException 사용자가 없을 때(토큰은 맞지만 계정이 지워졌다)
     */
    @Throws(AuthenticationFailedException::class)
    fun save(pushToken: PushToken): PushToken

    // 그 사용자의 기기 토큰(등록한 순서는 따지지 않는다). 탈퇴한 계정이면 비어 있다(#22)
    fun findAllByUser(userId: UserId): List<PushToken>

    // 그 사용자의 것만 지운다. 없거나 다른 사용자의 것이면 false
    fun delete(userId: UserId, pushTokenId: PushTokenId): Boolean

    // 탈퇴한 계정의 기기 토큰을 모두 지우고 그 수를 돌려준다(#22)
    fun deleteOfWithdrawnUsers(): Int
}
