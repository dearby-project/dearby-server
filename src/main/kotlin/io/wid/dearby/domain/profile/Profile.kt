package io.wid.dearby.domain.profile

import io.wid.dearby.domain.UserId
import java.time.OffsetDateTime

// 프로필(docs/api/profile.md). user와 따로 둔 도메인이고 사용자 id로만 user를 가리킨다. handle은 소문자로 바꾼 값(HandleRules).
// createdAt은 프로필을 만든 시각이고 내 프로필 응답의 가입 시각(joinedAt)으로 보인다(2026-11-09 사용자 결정, #25)
data class Profile(val userId: UserId, val handle: String, val fields: ProfileFields, val createdAt: OffsetDateTime)
