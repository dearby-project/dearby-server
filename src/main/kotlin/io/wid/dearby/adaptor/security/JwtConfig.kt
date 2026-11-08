package io.wid.dearby.adaptor.security

import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtValidators
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder

// 서비스 access token 서명·검증 키. JwtDecoder 빈은 이것 하나다(리소스 서버가 쓴다).
// 애플·구글·디스코드 ID 토큰 디코더는 빈으로 두지 않고 각 확인 구현 안에만 둔다(2026-11-08 사용자 결정)
@Configuration
@EnableConfigurationProperties(JwtProperties::class)
class JwtConfig {

    @Bean
    fun rsaKey(jwtProperties: JwtProperties): RSAKey = loadOrCreateRsaKey(jwtProperties.keyPath)

    @Bean
    fun jwtEncoder(rsaKey: RSAKey): JwtEncoder = NimbusJwtEncoder(ImmutableJWKSet(JWKSet(rsaKey)))

    @Bean
    fun jwtDecoder(rsaKey: RSAKey, jwtProperties: JwtProperties): JwtDecoder =
        NimbusJwtDecoder.withPublicKey(rsaKey.toRSAPublicKey()).build().apply {
            setJwtValidator(JwtValidators.createDefaultWithIssuer(jwtProperties.issuer))
        }
}
