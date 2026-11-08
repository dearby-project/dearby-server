package io.wid.dearby.application.auth

// 보관한 애플 토큰(AppleTokenRepository): 폐기할 refresh token과 그 토큰을 받은 앱
data class StoredAppleToken(val clientId: String, val refreshToken: String)
