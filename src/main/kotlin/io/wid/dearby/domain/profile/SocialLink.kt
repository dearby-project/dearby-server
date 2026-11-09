package io.wid.dearby.domain.profile

import io.wid.dearby.domain.InvalidInputException
import java.net.URI

// 소셜 링크 하나(docs/api/profile.md "소셜 링크"). value는 종류에 따라 그 서비스의 사용자 이름(주소는 클라이언트가 붙인다, #20)이거나
// Notion 페이지 주소다. externalId는 연결 종류의 그 서비스 계정 id(GitHub 사용자 id)이고 다른 종류는 null이다.
// isPublic은 교환 전 프로필에 보일지다(#33). 불변이고 규칙은 init이 보므로 copy로도 어길 수 없다(#35).
// 사용자가 넣은 값은 entered로 만들고, 연결한 계정은 Profile.connect가 그 서비스가 준 값(형식을 보지 않는다)으로 만든다.
// 형식을 좁히면 이미 저장한 행을 불러오지 못할 수 있으니 그때는 마이그레이션으로 행을 고친다
data class SocialLink(val type: SocialLinkType, val value: String, val isPublic: Boolean, val externalId: String?) {
    init {
        // externalId는 연결 종류에만 있다(profile_social_links의 check와 같다). 사용자가 넣는 길(entered)은 연결 종류를 먼저 거절한다
        check(type.connected == (externalId != null)) { "$type social link with externalId $externalId" }
        when (type.kind) {
            SocialLinkKind.CONNECTED -> check(value.isNotBlank()) { "$type social link without username" }

            SocialLinkKind.USERNAME -> if (!type.matches(value)) {
                throw InvalidInputException("${type.label} 사용자 이름이 올바르지 않습니다")
            }

            SocialLinkKind.PAGE_URL -> requireNotionPageUrl(value)
        }
    }

    companion object {
        /**
         * 사용자가 넣은 소셜 링크(입력 종류): 앞뒤 공백을 지우고(사용자 이름은 앞의 @ 하나도 뗀다) 그 종류의 형식을 확인한다.
         * @throws InvalidInputException 연결 종류일 때(연결 경로로 넣는다), 값이 비었거나 형식에 맞지 않을 때
         */
        @Throws(InvalidInputException::class)
        fun entered(type: SocialLinkType, value: String?, isPublic: Boolean): SocialLink {
            val trimmed = value.orEmpty().trim()
            val entered = when (type.kind) {
                SocialLinkKind.CONNECTED -> throw InvalidInputException("${type.label} 계정은 연결해서 넣습니다")

                SocialLinkKind.USERNAME -> trimmed.removePrefix("@")
                    .ifEmpty { throw InvalidInputException("${type.label} 사용자 이름을 입력해 주세요") }

                SocialLinkKind.PAGE_URL -> trimmed.ifEmpty {
                    throw InvalidInputException("${type.label} 페이지 주소를 입력해 주세요")
                }
            }
            return SocialLink(type, entered, isPublic, externalId = null)
        }
    }
}

// 소셜 링크 종류. DB(profile_social_links.type)에는 이름 그대로(GITHUB), API에는 소문자(github)로 쓴다. label은 오류 문장에 넣는 이름이다.
// usernameFormat은 사용자가 입력하는 사용자 이름의 형식이다(근거는 docs/api/profile.md "소셜 링크"). 공식 규칙이 있으면 그대로 따르고,
// 공식 규칙이 없거나 실제 주소가 공식 규칙보다 넓으면 주소에 안전한 문자만 본다(맞는 이름을 막지 않으려는 것이다).
// 순서(응답에 오는 순서)는 이 선언 순서다. 종류를 늘리면 테이블의 check도 함께 바꾼다
enum class SocialLinkType(val label: String, val kind: SocialLinkKind, private val usernameFormat: Regex? = null) {
    // 사용자 이름을 입력받지 않고 GitHub 계정을 연결해서 넣는다(POST /v1/social-links/github)
    GITHUB("GitHub", SocialLinkKind.CONNECTED),

    // 공식: 직접 정하는 주소는 3~100자이고 공백·기호를 쓸 수 없다. 자동으로 정해진 주소에는 하이픈과 라틴 외 글자가 들어가므로 글자·숫자·하이픈을 받는다
    LINKEDIN("LinkedIn", SocialLinkKind.USERNAME, Regex("[\\p{L}\\p{M}\\p{N}-]{3,100}")),

    // 공식 규칙이 없다. 알려진 규칙(영문·숫자·밑줄·하이픈)의 문자만 보고 길이는 저장 칸(100자)까지 받는다
    BEHANCE("Behance", SocialLinkKind.USERNAME, Regex("[A-Za-z0-9_-]{1,100}")),

    // 공식: 3~30자, 글자 또는 글자·숫자·밑줄, 공백·문장부호 없음, 숫자만으로는 안 된다
    PINTEREST("Pinterest", SocialLinkKind.USERNAME, Regex("(?!\\d+$)[A-Za-z0-9_]{3,30}")),

    // 공식 규칙을 확인하지 못했다. Instagram과 연결한 계정은 사용자 이름이 Instagram과 같다고 알려져 있어
    // 연락처 Instagram과 같은 문자(영문·숫자·마침표·밑줄)와 30자만 본다. 주소는 앞에 @를 붙인다(threads.com/@이름)
    THREADS("Threads", SocialLinkKind.USERNAME, Regex("[A-Za-z0-9._]{1,30}")),

    // 공식: 2~24자, 영문·숫자·밑줄·마침표, 끝에는 마침표를 쓸 수 없다. 주소는 앞에 @를 붙인다(tiktok.com/@이름).
    // 연결(Login Kit, #62)이 생기기 전까지 직접 입력한다
    TIKTOK("TikTok", SocialLinkKind.USERNAME, Regex("[A-Za-z0-9._]{1,23}[A-Za-z0-9_]")),

    // 공식: 영숫자·마침표, 5자 이상. 예전 이름에는 더 짧은 것이 있어(facebook.com/zuck) 문자만 보고 길이는 저장 칸(100자)까지 받는다.
    // 사용자 이름이 없는 계정은 숫자 사용자 ID를 넣는다(같은 형식에 맞고 facebook.com/{ID}로 프로필이 열린다)
    FACEBOOK("Facebook", SocialLinkKind.USERNAME, Regex("[A-Za-z0-9.]{1,100}")),

    // 공식: 영문·숫자·밑줄, 15자까지(새 이름은 4자보다 길어야 한다). 예전 이름에는 더 짧은 것이 있어(x.com/ev) 최소 길이는 막지 않는다
    X("X", SocialLinkKind.USERNAME, Regex("[A-Za-z0-9_]{1,15}")),

    // 사용자 이름 대신 페이지 주소를 받고 형식만 본다(2026-11-09 사용자 결정 "노션은 링크 추가하면 링크 검증만 하자", #20)
    NOTION("Notion", SocialLinkKind.PAGE_URL),
    ;

    val apiName: String get() = name.lowercase()

    val connected: Boolean get() = kind == SocialLinkKind.CONNECTED

    fun matches(username: String): Boolean = usernameFormat?.matches(username) ?: false

    companion object {
        fun fromApiName(value: String): SocialLinkType? = entries.firstOrNull { it.apiName == value }
    }
}

// 소셜 링크를 넣는 법: 사용자 이름 입력, 페이지 주소 입력, 그 서비스 계정 연결
enum class SocialLinkKind { USERNAME, PAGE_URL, CONNECTED }

// Notion 페이지 주소의 호스트(지시받은 목록, 근거는 docs/api/profile.md "Notion 페이지 주소"): 웹에 게시한 페이지(이름.notion.site)와
// 앱의 페이지 주소(notion.so·www.notion.so). 2026년 6월부터 앱이 쓰는 app.notion.com을 더할지는 결정을 기다린다.
// 사용자 지정 도메인은 형식으로 가릴 수 없어 받지 않는다
private val NOTION_HOSTS = setOf("notion.so", "www.notion.so", "notion.site")
private const val NOTION_SITE_SUFFIX = ".notion.site"
private const val NOTION_URL_MAX = 500

// 네트워크로 열어 보지 않고 형식만 본다: https, 위 호스트(대소문자 무시), 사용자 정보(@)가 든 주소는 거절, 500자까지
private fun requireNotionPageUrl(url: String) {
    if (url.codePointCount(0, url.length) > NOTION_URL_MAX) {
        throw InvalidInputException("Notion 페이지 주소 길이는 ${NOTION_URL_MAX}자까지입니다")
    }
    val uri = runCatching { URI(url) }.getOrNull()
    val host = uri?.host?.lowercase()
    val valid = uri != null && host != null && uri.scheme?.lowercase() == "https" && uri.rawUserInfo == null &&
        (host in NOTION_HOSTS || host.endsWith(NOTION_SITE_SUFFIX))
    if (!valid) {
        throw InvalidInputException("Notion 페이지 주소는 https로 시작하는 notion.site·notion.so 주소여야 합니다")
    }
}
