package io.wid.dearby.adaptor.security

import io.wid.dearby.application.auth.AuthenticatedUser
import io.wid.dearby.application.auth.TokenPair
import io.wid.dearby.application.auth.required.RefreshTokenRepository
import io.wid.dearby.application.auth.required.TokenService
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.User
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.stereotype.Service
import java.time.Instant

// access token은 RS256 JWT(sub = 사용자 id, roles = 역할 이름, exp), refresh token은 JWT가 아닌 무작위 값(DB에는 해시만)
@Service
class JwtTokenService(
    private val encoder: JwtEncoder,
    private val refreshTokens: RefreshTokenRepository,
    private val properties: JwtProperties,
) : TokenService {

    override fun issue(user: User) = TokenPair(
        accessToken = accessToken(user),
        refreshToken = refreshTokens.issue(user.id, properties.refreshTokenTtl),
        user = AuthenticatedUser(user.id, user.roles),
    )

    override fun consumeRefreshToken(refreshToken: String): UserId? = refreshTokens.consume(refreshToken)

    private fun accessToken(user: User): String {
        val now = Instant.now()
        val claims = JwtClaimsSet.builder()
            .issuer(properties.issuer)
            .subject(user.id.toString())
            .claim(TokenClaims.ROLES, user.roles.map { it.name })
            .issuedAt(now)
            .expiresAt(now + properties.accessTokenTtl)
            .build()
        val header = JwsHeader.with(SignatureAlgorithm.RS256).build()
        return encoder.encode(JwtEncoderParameters.from(header, claims)).tokenValue
    }
}
