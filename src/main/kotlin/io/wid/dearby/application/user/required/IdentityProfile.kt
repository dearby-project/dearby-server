package io.wid.dearby.application.user.required

import io.wid.dearby.domain.user.IdentityProvider

// 외부 계정의 공통 정보. user가 쓰고 구현은 auth의 ExternalIdentity(제공자가 서명한 증표로 확인한 계정)와 저장된 연결(StoredIdentity)이다.
// avatarUrl: 구글 picture 클레임, 디스코드 아바타, 애플은 없다
interface IdentityProfile {
    val provider: IdentityProvider
    val subject: String // 제공자의 계정 id(애플·구글 sub, 디스코드 사용자 id)
    val email: String?
    val displayName: String?
    val avatarUrl: String?
}
