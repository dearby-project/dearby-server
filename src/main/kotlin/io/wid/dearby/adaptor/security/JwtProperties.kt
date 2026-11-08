package io.wid.dearby.adaptor.security

import org.springframework.boot.context.properties.ConfigurationProperties
import java.nio.file.Path
import java.time.Duration

// 서비스 토큰 설정(application.yaml dearby.jwt). 값이 없으면 기동하지 않는다
@ConfigurationProperties("dearby.jwt")
data class JwtProperties(
    val keyPath: Path, // RSA 개인키(PKCS#8 PEM). 없으면 기동할 때 만든다. 여러 서버·재배포 사이에 유지되는 경로여야 한다
    val issuer: String, // access token의 iss. 검증도 이 값으로 한다
    val accessTokenTtl: Duration,
    val refreshTokenTtl: Duration,
) {
    init {
        require(issuer.isNotBlank()) { "dearby.jwt.issuer(JWT_ISSUER)가 비어 있습니다" }
    }
}
