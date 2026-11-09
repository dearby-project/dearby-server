package io.wid.dearby.domain.profile

// 링크 하나: 개인 사이트·블로그처럼 소셜 링크 종류에 없는 주소. url은 http·https 주소, title은 선택(ProfileFields.normalized가 확인한다).
// isPublic은 교환 전 프로필에 보일지다(#33)
data class ProfileLink(val url: String, val title: String?, val isPublic: Boolean)
