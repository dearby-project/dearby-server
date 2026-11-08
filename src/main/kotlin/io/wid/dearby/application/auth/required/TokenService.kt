package io.wid.dearby.application.auth.required

import io.wid.dearby.application.auth.TokenPair
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.User

// 서비스 토큰 발급·소비(JWT 서명). 구현은 adaptor/security
interface TokenService {

    // 새 refresh token을 저장하고 access token을 서명해 함께 돌려준다
    fun issue(user: User): TokenPair

    // refresh token을 폐기하고 주인 id를 돌려준다. 무효·만료·이미 쓴 토큰이면 null(같은 토큰은 한 번만 성공)
    fun consumeRefreshToken(refreshToken: String): UserId?
}
