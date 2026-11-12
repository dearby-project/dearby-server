package io.wid.dearby.domain

// 응답 글의 언어(2026-11-11 사용자 결정). 요청의 Accept-Language에서 웹 어댑터가 고른다(adaptor/web/AcceptLanguage.kt)
enum class Language(val tag: String) {
    KO("ko"),
    EN("en"),
}

// 운영자가 언어마다 넣는 글(직무 · 직급 분류 이름, 나중에 자격 키에도 쓴다). 한국어는 필수, 영어는 선택(없으면 null).
// 글의 길이 · 형식 규칙은 쓰는 도메인이 정한다
data class LocalizedText(val ko: String, val en: String? = null) {

    // 응답에 내릴 글 하나: 고른 언어의 글, 없으면 영어, 그것도 없으면 한국어. language가 null이면 요청이 언어를 고르지 않은 것이다
    fun pick(language: Language?): String = when (language) {
        Language.KO -> ko
        Language.EN, null -> en ?: ko
    }

    // 언어마다 글에 같은 변환을 한다(영어는 있을 때만)
    fun map(transform: (String) -> String) = LocalizedText(transform(ko), en?.let(transform))
}
