package io.wid.dearby.application.auth.required

import io.wid.dearby.domain.user.IdentityProvider

// 간편 로그인 증표: 클라이언트가 제공자에게 받아 보내는 값. 모양은 제공자마다 달라 그 제공자의 adaptor가 정한다.
// 로그인(POST /v1/auth/{provider})과 연결(POST /v1/me/identities/{provider})이 같은 증표를 받는다
interface ProviderCredential {
    val provider: IdentityProvider
}
