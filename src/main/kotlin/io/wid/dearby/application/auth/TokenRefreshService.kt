package io.wid.dearby.application.auth

import io.wid.dearby.application.auth.required.TokenService
import io.wid.dearby.application.user.UserService
import io.wid.dearby.domain.AuthenticationFailedException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

// refresh token 회전과 로그아웃(POST /v1/auth/refresh·logout)
@Service
class TokenRefreshService(private val userService: UserService, private val tokenService: TokenService) {

    /**
     * 쓴 refresh token은 폐기하고(회전) 사용자를 다시 읽어 최신 역할로 새 쌍을 발급한다. 발급이 실패하면 폐기도 되돌린다.
     * 세션을 연 제공자는 쓴 토큰의 것을 그대로 잇는다(#56).
     * 탈퇴한 계정은 지워진 계정과 같다(탈퇴가 refresh token을 지우지만, 겹친 refresh가 넣은 토큰이 남아도 여기서 막는다, #69).
     * @throws AuthenticationFailedException refresh token이 없거나 만료·폐기됐거나 이미 쓰였을 때, 계정이 탈퇴했거나 지워졌을 때
     */
    @Throws(AuthenticationFailedException::class)
    @Transactional
    fun refresh(refreshToken: String): TokenPair {
        val owner = tokenService.consumeRefreshToken(refreshToken)
            ?: throw AuthenticationFailedException(INVALID)
        val user = userService.findById(owner.userId)?.takeUnless { it.withdrawn }
            ?: throw AuthenticationFailedException(INVALID, "User not found or withdrawn: ${owner.userId}")
        return tokenService.issue(user, owner.provider)
    }

    // 이미 무효여도 성공으로 본다
    fun logout(refreshToken: String) {
        tokenService.consumeRefreshToken(refreshToken)
    }

    private companion object {
        const val INVALID = "refresh token이 없거나 만료되었습니다"
    }
}
