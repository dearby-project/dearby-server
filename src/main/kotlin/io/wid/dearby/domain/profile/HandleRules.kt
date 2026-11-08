package io.wid.dearby.domain.profile

import java.time.Duration

// 핸들 규칙(docs/api/profile.md "핸들"). 핸들은 웹 주소(/{핸들})에도 쓰인다. 만들 때와 바꿀 때 같은 규칙을 쓴다.
// 다른 사람이 쓰고 있는지는 저장소를 봐야 해서 ProfileService가 본다
object HandleRules {
    const val MIN_LENGTH = 3
    const val MAX_LENGTH = 20

    // 바꾼 뒤 옛 핸들로 찾으면 새 프로필을 주고 다른 사람이 그 핸들을 쓰지 못하게 막는 기간
    val REUSE_BLOCK: Duration = Duration.ofDays(30)

    // 영문 소문자·숫자·밑줄 묶음을 마침표 하나로 잇는다: 마침표는 처음과 끝에 두거나 이어 쓸 수 없다
    private val FORMAT = Regex("[a-z0-9_]+(\\.[a-z0-9_]+)*")

    // 예약어(완전 일치). 목록은 여기 하나만 두고 docs/api/profile.md "예약어"에 같은 목록을 적는다
    val RESERVED: Set<String> = setOf(
        // 웹 최상위 경로·파일과 겹칠 이름: 2026-11-09 사용자 목록
        "settings",
        "login",
        "logout",
        "cards",
        "activities",
        "programs",
        "users",
        "profiles",
        "api",
        "v1",
        "auth",
        "admin",
        "help",
        "support",
        "about",
        "terms",
        "privacy",
        "www",
        "static",
        "_next",
        "favicon.ico",
        "robots.txt",
        "sitemap.xml",
        // 웹 최상위 경로와 겹칠 이름: 시안의 탭·화면(홈·발견·알림·내 프로필)
        "home",
        "discover",
        "notifications",
        "me",
        "profile",
        // 브랜드·운영자로 보일 이름
        "dearby",
        "wid",
        "official",
        "staff",
        "administrator",
        "root",
        "system",
        "operator",
        "moderator",
        // 값이 비었을 때 화면에 찍히는 글자와 헷갈릴 이름
        "null",
        "undefined",
    )

    // 대소문자를 가리지 않으므로 소문자로 바꿔 확인하고 저장한다. 앞의 @는 받지 않는다(형식 오류)
    fun normalize(raw: String): String = raw.lowercase()

    // 형식이 틀렸으면 INVALID, 예약어면 RESERVED, 둘 다 아니면 null
    fun problemOf(handle: String): HandleProblem? = when {
        handle.length !in MIN_LENGTH..MAX_LENGTH || !FORMAT.matches(handle) -> HandleProblem.INVALID
        handle in RESERVED -> HandleProblem.RESERVED
        else -> null
    }
}

// 핸들을 쓸 수 없는 까닭. code는 오류 응답의 code와 사용 가능 확인 응답의 reason에 같은 값으로 쓴다
enum class HandleProblem {
    INVALID, // 형식이 틀림(400)
    RESERVED, // 예약어(400)
    TAKEN, // 다른 사람의 지금 핸들이거나 다른 사람이 30일 안에 놓은 옛 핸들(409)
    ;

    val code: String get() = "HANDLE_$name"
}
