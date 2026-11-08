package io.wid.dearby.domain.organization

// 조직 주소(slug) 규칙(docs/api/organization.md "slug"). 웹 주소의 첫 경로로 쓰므로 웹이 쓰는 최상위 경로와 겹치는 이름은 막는다.
// 형식은 DB check(V5__organizations.sql)와 같다
object OrganizationSlug {
    const val MIN_LENGTH = 2
    const val MAX_LENGTH = 40

    // 소문자 a~z·숫자를 하이픈 하나로 잇는다: 하이픈으로 시작·끝나거나 두 번 잇지 않는다
    const val PATTERN = "^[a-z0-9]+(-[a-z0-9]+)*$"

    // 웹 최상위 경로와 겹칠 수 있는 이름. 웹 경로를 정하면 그 목록과 맞춘다
    private val reserved = setOf(
        // 화면·자원
        "activities", "programs", "organizations", "orgs", "events", "cards", "projects", "regions", "fields",
        "tags", "apps", "users", "profiles", "profile", "discover", "explore", "search", "map", "calendar",
        "feed", "follow", "following", "followers", "favorites", "notifications", "settings", "me", "my", "home",
        "wallet", "qr", "share", "invite",
        // 로그인·계정
        "auth", "login", "logout", "signin", "signout", "signup", "join", "register", "account", "oauth",
        "callback", "verify",
        // 서버·정적 파일
        "admin", "api", "v1", "www", "app", "static", "assets", "public", "images", "img", "media", "files",
        "uploads", "cdn", "health", "status", "robots", "sitemap", "favicon", "manifest", "well-known",
        // 안내·정책
        "about", "help", "support", "contact", "terms", "privacy", "policy", "legal", "blog", "news", "docs",
        "faq", "careers", "jobs", "press", "download",
        // 그 밖의 예약 의미
        "dearby", "official", "system", "null", "undefined", "new", "edit",
    )

    fun isReserved(slug: String): Boolean = slug in reserved
}
