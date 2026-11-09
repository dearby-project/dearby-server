package io.wid.dearby.application.user.required

import io.wid.dearby.domain.user.IdentityProvider

// 외부 계정의 공통 정보. user가 쓰고 구현은 auth의 ExternalIdentity(제공자가 서명한 증표로 확인한 계정)와 저장된 연결(StoredIdentity)이다.
// 이름·이메일·사진을 제공자의 어느 값에서 가져오는지는 그 제공자의 adaptor가 정한다. 사진이 없는 제공자는 avatarUrl이 늘 null이다.
// username은 그 서비스에서 사람을 찾는 고유 사용자 이름(디스코드 친구 추가, #49)이고 없는 제공자는 늘 null이다
interface IdentityProfile {
    val provider: IdentityProvider
    val subject: String // 제공자의 계정 id(ID 토큰의 sub)
    val email: String?
    val displayName: String?
    val avatarUrl: String?
    val username: String?

    // 이 정보에 실려 오지 않은 항목. 다시 로그인하거나 다시 연결해 정보를 바꿀 때 저장된 값을 그대로 둔다(실려 온 빈 값은 지운다). 기본: 모두 실려 왔다
    val unsentFields: Set<IdentityField> get() = emptySet()
}

// 제공자가 보내지 않을 수 있는 항목(unsentFields). 이메일은 보내지 않은 것으로 보는 제공자가 없어 늘 받은 값으로 바꾼다(없으면 비운다)
enum class IdentityField { DISPLAY_NAME, AVATAR_URL }
