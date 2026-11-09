package io.wid.dearby.domain.profile

import io.wid.dearby.domain.InvalidInputException
import java.net.URI

// 프로필 글 칸·주소의 정리와 검사(Profile·ProfileLink가 함께 쓴다). 정리는 만들기·고치기 메서드가 하고 init은 검사만 한다(#35)

// 받은 값의 앞뒤 공백을 지우고 비면 null
internal fun trimmedOrNull(value: String?): String? = value?.trim()?.ifEmpty { null }

// 정리된 글 칸의 규칙: 글자 수(유니코드 문자, DB varchar와 같다), 줄바꿈은 여러 줄 칸(소개)만, 다른 제어 문자는 받지 않는다.
// 앞뒤 공백이 남은 값은 정리를 거치지 않은 것이라 사용자가 만들 수 없다(check)
internal fun requireText(value: String?, label: String, max: Int, multiline: Boolean = false) {
    if (value == null) return
    check(value.isNotEmpty() && value == value.trim()) { "$label is not normalized" }
    if (value.codePointCount(0, value.length) > max) throw InvalidInputException("$label 길이는 ${max}자까지입니다")
    if (value.any { it.isISOControl() && !(multiline && it == '\n') }) {
        throw InvalidInputException("${label}에 쓸 수 없는 문자가 있습니다")
    }
}

private val WEB_SCHEMES = setOf("http", "https")

// 스킴(http·https)과 호스트가 있는 절대 주소. 스킴을 붙여 주지 않는다. label은 '링크'처럼 받침 없이 끝난다
internal fun requireWebUrl(url: String, label: String, max: Int) {
    requireText(url, label, max)
    val uri = runCatching { URI(url) }.getOrNull()
    if (uri == null || uri.scheme?.lowercase() !in WEB_SCHEMES || uri.host.isNullOrEmpty()) {
        throw InvalidInputException("${label}는 http나 https로 시작하는 주소여야 합니다")
    }
}
