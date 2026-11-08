package io.wid.dearby.application.auth

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.UserRole

// 로그인·refresh 응답. user는 클라이언트가 화면 권한 등에 쓰는 사용자 id·역할이고 같은 값이 access token의 sub·roles 클레임에도 있다. 서버는 토큰만 믿는다
data class TokenPair(val accessToken: String, val refreshToken: String, val user: AuthenticatedUser)

// 토큰을 발급받은 사용자. 역할은 발급 시점 기준이라 바뀌면 다음 refresh에 반영된다
data class AuthenticatedUser(val id: UserId, val roles: List<UserRole>)
