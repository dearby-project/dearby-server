package io.wid.dearby.adaptor.security

import io.wid.dearby.application.auth.AuthenticatedUser
import io.wid.dearby.application.auth.TokenPair
import io.wid.dearby.application.auth.required.RefreshTokenOwner
import io.wid.dearby.application.auth.required.RefreshTokenRepository
import io.wid.dearby.application.auth.required.TokenService
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.IdentityProvider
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
    private val jwtEncoder: JwtEncoder,
    private val refreshTokenRepository: RefreshTokenRepository,
    private val jwtProperties: JwtProperties,
) : TokenService {

    override fun issue(user: User, provider: IdentityProvider?) = TokenPair(
        accessToken = accessToken(user),
        refreshToken = refreshTokenRepository.issue(
            user.id,
            provider,
            jwtProperties.refreshTokenTtl,
        ),
        user = AuthenticatedUser(user.id, user.grantedRoles),
        provider = provider?.apiName,
    )

    override fun consumeRefreshToken(refreshToken: String): RefreshTokenOwner? =
        refreshTokenRepository.consume(refreshToken)

    override fun revokeAll(userId: UserId) = refreshTokenRepository.deleteAll(userId)

    private fun accessToken(user: User): String {
        val now = Instant.now()
        val claims = JwtClaimsSet.builder()
            .issuer(jwtProperties.issuer)
            .subject(user.id.toString())
            .claim(TokenClaims.ROLES, user.grantedRoles.map { it.name })
            .issuedAt(now)
            .expiresAt(now + jwtProperties.accessTokenTtl)
            .build()
        val header = JwsHeader.with(SignatureAlgorithm.RS256).build()
        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).tokenValue
    }
}
