package io.wid.dearby.domain.verification

// 확인 기록의 출처: 서버가 바깥에서 목록을 받아 돌려주는 곳(docs/api/project.md "확인 기록", #82)과 GitHub 기여 수를 센 곳(#84).
// 값을 더하면 DB check 제약(verified_items.verified_source)에도 이름을 더한다
enum class VerifiedSource {
    PLAY_CONSOLE, // 항목 키는 패키지 이름
    APP_STORE_CONNECT, // 항목 키는 앱 번호
    GITHUB, // 항목 키는 소유자/저장소
    GITHUB_CONTRIBUTION, // 항목 키는 소유자/저장소. 그 저장소에서 센 기여 수를 함께 둔다(목록에 있었다는 기록이 아니다)

    ;

    // 기록하고 찾을 때 해시에 넣는 키 모양. GitHub 이름은 대소문자를 가리지 않아 소문자로 맞춘다
    fun itemKey(value: String): String = if (this == GITHUB || this == GITHUB_CONTRIBUTION) value.lowercase() else value
}
