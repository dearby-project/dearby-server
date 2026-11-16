package io.wid.dearby.application.profile.required

import io.wid.dearby.domain.profile.Profile

// 프로필 항목을 가리키는 다른 도메인의 기록(지금은 명함에 담은 항목, docs/api/card.md "프로필에서 없어진 항목")을 프로필에 맞추는 포트.
// 명함은 프로필 항목을 값이 아니라 가리키는 표시로 담으므로, 프로필에서 지운 항목의 표시가 남으면 같은 값을 다시 넣었을 때 주인이 고르지
// 않았는데도 명함에 되살아난다. card의 저장소가 구현한다(profile은 card를 모른다, organization의 OrganizationJobTransfer와 같은 방식).
// 프로필 저장과 같은 트랜잭션에서 부른다
interface ProfileItemReferences {

    // 저장한 프로필에 더는 없는 항목(비운 실명 · 지금 상태 · 소개 · 희망 직무, 지운 현직업 · 소셜 링크 · 링크 · 연락처)을 가리키는 표시를 지운다
    fun forgetMissing(profile: Profile)
}
