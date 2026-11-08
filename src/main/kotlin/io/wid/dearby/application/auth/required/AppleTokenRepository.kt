package io.wid.dearby.application.auth.required

import io.wid.dearby.application.auth.StoredAppleToken

// 애플 토큰 저장소(auth 소유, apple_tokens): 연결 해제·계정 삭제 때 폐기할 애플 refresh token. 구현은 adaptor/persistence
interface AppleTokenRepository {

    // 로그인·연결 뒤 저장하거나 새 토큰으로 바꾼다(upsert). 그 애플 계정이 사용자에게 연결돼 있어야 한다
    fun save(subject: String, clientId: String, refreshToken: String)

    fun find(subject: String): StoredAppleToken?
}
