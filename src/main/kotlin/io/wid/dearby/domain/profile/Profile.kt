package io.wid.dearby.domain.profile

import io.wid.dearby.domain.UserId
import java.time.OffsetDateTime

// 프로필(docs/api/profile.md). user와 따로 둔 도메인이고 사용자 id로만 user를 가리킨다. handle은 소문자로 바꾼 값(HandleRules).
// connectedSocialLinks는 연결로 넣은 소셜 링크(GitHub)다. 사용자가 고치기로 바꾸는 항목(fields.socialLinks)과 따로 두어
// 고치기가 연결을 지우거나 바꾸지 못하게 한다(#20).
// createdAt은 프로필을 만든 시각이고 내 프로필 응답의 가입 시각(joinedAt)으로 보인다(2026-11-09 사용자 결정, #25)
data class Profile(
    val userId: UserId,
    val handle: String,
    val fields: ProfileFields,
    val connectedSocialLinks: List<SocialLink>,
    val createdAt: OffsetDateTime,
) {
    // 응답에 싣는 소셜 링크: 입력한 것과 연결한 것을 종류 순서로 합친다
    val allSocialLinks: List<SocialLink> get() = (fields.socialLinks + connectedSocialLinks).sortedBy { it.type }
}
