package io.wid.dearby.application.auth.required

import io.wid.dearby.application.auth.TokenPair
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.User

// 서비스 토큰 발급·소비(JWT 서명). 구현은 adaptor/security
interface TokenService {

    // 새 refresh token을 저장하고 access token을 서명해 함께 돌려준다. 역할은 User.grantedRoles(탈퇴한 계정은 DELETED만)
    fun issue(user: User): TokenPair

    // refresh token을 폐기하고 주인 id를 돌려준다. 무효·만료·이미 쓴 토큰이면 null(같은 토큰은 한 번만 성공)
    fun consumeRefreshToken(refreshToken: String): UserId?

    // 그 사용자의 refresh token을 모두 지운다(탈퇴). 이미 발급한 access token은 수명(1분)이 지나면 끝난다
    fun revokeAll(userId: UserId)
}
