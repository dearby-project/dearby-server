package io.wid.dearby.domain.profile

// 소셜 링크 하나. url은 http·https 주소(ProfileFields.normalized가 확인한다)
data class SocialLink(val type: SocialLinkType, val url: String)

// 소셜 링크 종류: 메인 시안 ㉗-j3의 GitHub·인스타그램. DB(profile_social_links.type)에는 이름 그대로(GITHUB),
// API에는 소문자(github)로 쓴다. label은 오류 문장에 넣는 이름이다. 종류를 늘리면 테이블의 check도 함께 바꾼다
enum class SocialLinkType(val label: String) {
    GITHUB("GitHub"),
    INSTAGRAM("인스타그램"),
    ;

    val apiName: String get() = name.lowercase()

    companion object {
        fun fromApiName(value: String): SocialLinkType? = entries.firstOrNull { it.apiName == value }
    }
}
