package io.wid.dearby.domain.profile

// 소셜 링크 하나(docs/api/profile.md "소셜 링크"). username은 그 서비스의 사용자 이름이고 주소(도메인)는 클라이언트가 붙인다
// (2026-11-09 사용자 결정, #20). 사용자가 입력한 값은 ProfileFields.normalized가 다듬고 확인한다. isPublic은 교환 전 프로필에 보일지다(#33)
data class SocialLink(val type: SocialLinkType, val username: String, val isPublic: Boolean)

// 소셜 링크 종류. DB(profile_social_links.type)에는 이름 그대로(GITHUB), API에는 소문자(github)로 쓴다. label은 오류 문장에 넣는 이름이다.
// usernameFormat은 사용자가 입력하는 사용자 이름의 형식이다(근거는 docs/api/profile.md "소셜 링크"). 공식 규칙이 있으면 그대로 따르고,
// 공식 규칙이 없거나 실제 주소가 공식 규칙보다 넓으면 주소에 안전한 문자만 본다(맞는 이름을 막지 않으려는 것이다).
// 형식이 없는 종류는 연결 종류다: 사용자 이름을 입력받지 않고 그 서비스 계정을 연결해서 넣는다(GitHub, POST /v1/social-links/github).
// 종류를 늘리면 테이블의 check도 함께 바꾼다
enum class SocialLinkType(val label: String, private val usernameFormat: Regex?) {
    GITHUB("GitHub", null),

    // 공식: 직접 정하는 주소는 3~100자이고 공백·기호를 쓸 수 없다. 자동으로 정해진 주소에는 하이픈과 라틴 외 글자가 들어가므로 글자·숫자·하이픈을 받는다
    LINKEDIN("LinkedIn", Regex("[\\p{L}\\p{M}\\p{N}-]{3,100}")),

    // 공식 규칙이 없다. 알려진 규칙(영문·숫자·밑줄·하이픈)의 문자만 보고 길이는 저장 칸(100자)까지 받는다
    BEHANCE("Behance", Regex("[A-Za-z0-9_-]{1,100}")),

    // 공식: 3~30자, 글자 또는 글자·숫자·밑줄, 공백·문장부호 없음, 숫자만으로는 안 된다
    PINTEREST("Pinterest", Regex("(?!\\d+$)[A-Za-z0-9_]{3,30}")),
    ;

    val apiName: String get() = name.lowercase()

    val connected: Boolean get() = usernameFormat == null

    fun matches(username: String): Boolean = usernameFormat?.matches(username) ?: false

    companion object {
        fun fromApiName(value: String): SocialLinkType? = entries.firstOrNull { it.apiName == value }
    }
}
