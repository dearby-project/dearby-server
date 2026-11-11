package io.wid.dearby.adaptor.web

import io.wid.dearby.domain.Language
import java.util.Locale

// 요청의 Accept-Language 헤더 값에서 응답 글의 언어를 고른다(q값 순, ko-KR은 ko로 줄여 맞춘다). 헤더가 없거나, 형식이 틀리거나,
// 지원하는 언어가 없으면 null이고 LocalizedText.pick이 영어, 그다음 한국어로 내린다. JVM 기본 로캘(LocaleContextHolder,
// request.locale)은 서버마다 달라 쓰지 않는다. 컨트롤러는 @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false)로 받아 넘긴다
fun preferredLanguage(acceptLanguage: String?): Language? {
    if (acceptLanguage.isNullOrBlank()) return null
    val ranges = try {
        Locale.LanguageRange.parse(acceptLanguage)
    } catch (_: IllegalArgumentException) {
        return null
    }
    val tag = Locale.lookupTag(ranges, Language.entries.map { it.tag }) ?: return null
    return Language.entries.first { it.tag == tag }
}
