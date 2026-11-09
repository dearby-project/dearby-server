package io.wid.dearby.domain.profile

import io.wid.dearby.domain.InvalidInputException

// 소셜 링크 하나(docs/api/profile.md "소셜 링크"). username은 그 서비스의 사용자 이름이고 주소(도메인)는 클라이언트가 붙인다
// (2026-11-09 사용자 결정, #20). externalId는 연결 종류의 그 서비스 계정 id(GitHub 사용자 id)이고 입력 종류는 null이다.
// isPublic은 교환 전 프로필에 보일지다(#33). 불변이고 규칙은 init이 보므로 copy로도 어길 수 없다(#35).
// 사용자가 넣은 값은 entered로, 연결한 계정은 connected로 만든다.
// 사용자 이름 형식을 좁히면 이미 저장한 행을 불러오지 못할 수 있으니 그때는 마이그레이션으로 행을 고친다
data class SocialLink(val type: SocialLinkType, val username: String, val isPublic: Boolean, val externalId: String?) {
    init {
        // externalId는 연결 종류에만 있다(profile_social_links의 check와 같다). 사용자가 넣는 길(entered)은 연결 종류를 먼저 거절한다
        check(type.connected == (externalId != null)) { "$type social link with externalId $externalId" }
        if (type.connected) {
            check(username.isNotBlank()) { "$type social link without username" }
        } else if (!type.matches(username)) {
            throw InvalidInputException("${type.label} 사용자 이름이 올바르지 않습니다")
        }
    }

    companion object {
        /**
         * 사용자가 넣은 소셜 링크(입력 종류): 앞뒤 공백과 앞의 @ 하나를 떼고 그 서비스의 사용자 이름 형식을 확인한다.
         * @throws InvalidInputException 연결 종류일 때(연결 경로로 넣는다), 사용자 이름이 비었거나 형식에 맞지 않을 때
         */
        @Throws(InvalidInputException::class)
        fun entered(type: SocialLinkType, username: String?, isPublic: Boolean): SocialLink {
            if (type.connected) throw InvalidInputException("${type.label} 계정은 연결해서 넣습니다")
            val trimmed = username.orEmpty().trim().removePrefix("@")
            if (trimmed.isEmpty()) throw InvalidInputException("${type.label} 사용자 이름을 입력해 주세요")
            return SocialLink(type, trimmed, isPublic, externalId = null)
        }

        // 연결한 계정(연결 종류): 그 서비스가 준 사용자 이름과 계정 id. 서비스가 준 값이라 형식을 보지 않는다
        fun connected(type: SocialLinkType, username: String, externalId: String, isPublic: Boolean) =
            SocialLink(type, username, isPublic, externalId)
    }
}

// 소셜 링크 종류. DB(profile_social_links.type)에는 이름 그대로(GITHUB), API에는 소문자(github)로 쓴다. label은 오류 문장에 넣는 이름이다.
// usernameFormat은 사용자가 입력하는 사용자 이름의 형식이다(근거는 docs/api/profile.md "소셜 링크"). 공식 규칙이 있으면 그대로 따르고,
// 공식 규칙이 없거나 실제 주소가 공식 규칙보다 넓으면 주소에 안전한 문자만 본다(맞는 이름을 막지 않으려는 것이다).
// 형식이 없는 종류는 연결 종류다: 사용자 이름을 입력받지 않고 그 서비스 계정을 연결해서 넣는다(GitHub, POST /v1/social-links/github).
// 순서(응답에 오는 순서)는 이 선언 순서다. 종류를 늘리면 테이블의 check도 함께 바꾼다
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
