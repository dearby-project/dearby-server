package io.wid.dearby.application.auth.required

// 애플 토큰 폐기(client secret은 .p8 키로 서명). 구현은 adaptor/identity/apple
interface AppleTokenClient {

    // 보관한 애플 refresh token을 폐기한다. 키가 없거나 실패하면 false(해제·삭제는 막지 않는다)
    fun revoke(refreshToken: String, clientId: String): Boolean
}
