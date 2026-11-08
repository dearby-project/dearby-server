package io.wid.dearby.adaptor.security

// access token 클레임 이름. 발급은 JwtTokenService, 권한 변환은 application.yaml의 authorities-claim-name(같은 값이어야 한다)
object TokenClaims {
    const val ROLES = "roles" // 사용자 역할 이름 목록(UserRole). 검증 쪽은 "ROLE_" 접두사를 붙여 권한으로 쓴다(@RolesAllowed)
}
