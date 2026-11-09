package io.wid.dearby.application.auth.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.IdentityProvider
import java.time.Duration

// refresh token 저장. 원문은 저장하지 않고 해시만 둔다. 구현은 adaptor/persistence
interface RefreshTokenRepository {

    // 새 무작위 토큰을 만들어 해시와 세션을 연 제공자를 저장하고 원문을 돌려준다
    fun issue(userId: UserId, provider: IdentityProvider?, ttl: Duration): String

    // 유효한 토큰이면 폐기하고 주인과 세션을 연 제공자를 돌려준다. 같은 토큰으로 동시에 요청해도 한 번만 성공
    fun consume(token: String): RefreshTokenOwner?

    // 그 사용자의 토큰 행을 모두 지운다
    fun deleteAll(userId: UserId)
}

// 쓴 refresh token의 주인과 그 세션을 연 로그인 제공자(V17 전에 만든 세션과 그 회전은 null, #56)
data class RefreshTokenOwner(val userId: UserId, val provider: IdentityProvider?)
