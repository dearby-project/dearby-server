package io.wid.dearby.domain.profile

import io.wid.dearby.domain.UserId

// 프로필(docs/api/profile.md). user와 따로 둔 도메인이고 사용자 id로만 user를 가리킨다. handle은 소문자로 바꾼 값(HandleRules)
data class Profile(val userId: UserId, val handle: String, val fields: ProfileFields)
