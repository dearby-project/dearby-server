package io.wid.dearby.application.auth

// 애플 웹 방식 콜백(애플 form_post)에서 받은 값. 모두 선택: 취소·오류면 state·error만 오고, displayName은 첫 인가 때만 온다.
// authorizationCode는 애플의 authorization code(애플 토큰으로 바꿔 둔다)
data class AppleWebCallback(
    val state: String?,
    val idToken: String?,
    val authorizationCode: String?,
    val displayName: String?,
    val error: String?,
)
