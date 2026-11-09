package io.wid.dearby.adaptor.web

import io.wid.dearby.domain.UserId
import org.springframework.security.oauth2.jwt.Jwt
import java.util.UUID

// access token의 sub = 사용자 id(JwtTokenService). 로그인 사용자용 핸들러가 @AuthenticationPrincipal Jwt에서 읽는다
internal fun Jwt.userId(): UserId = UUID.fromString(subject)
