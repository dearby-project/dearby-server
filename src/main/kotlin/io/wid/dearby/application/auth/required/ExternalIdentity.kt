package io.wid.dearby.application.auth.required

import io.wid.dearby.application.user.required.IdentityProfile

// 제공자가 서명한 증표로 확인한 외부 계정(LoginProvider.verify가 돌려준다). user 쪽에는 공통 정보(IdentityProfile)로 넘기고,
// 제공자마다 다른 정보(제공자 토큰 등)는 그 제공자의 adaptor가 정한 타입에만 둔다
interface ExternalIdentity : IdentityProfile
