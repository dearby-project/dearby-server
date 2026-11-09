package io.wid.dearby.domain.profile

import io.wid.dearby.domain.InvalidInputException

// 링크 하나: 개인 사이트·블로그처럼 소셜 링크 종류에 없는 주소. url은 http·https 절대 주소, title은 선택이고 한 줄.
// isPublic은 교환 전 프로필에 보일지다(#33). 불변이고 규칙은 init이 보므로 copy로도 어길 수 없다(#35).
// 사용자가 넣은 값은 entered로 정리해 만든다. 개수·같은 주소 금지는 Profile이 본다
data class ProfileLink(val url: String, val title: String?, val isPublic: Boolean) {
    init {
        requireWebUrl(url, "링크", URL_MAX)
        requireText(title, "링크 이름", TITLE_MAX)
    }

    companion object {
        // 시안에 숫자가 없어 정한 기본값이다(2026-11-09). DB 칸 길이(profile_links)와 같다
        const val URL_MAX = 500
        const val TITLE_MAX = 30

        /**
         * 사용자가 넣은 링크: 주소와 이름의 앞뒤 공백을 지우고 비운 이름은 null로 둔다.
         * @throws InvalidInputException 주소가 비었거나 규칙에 맞지 않을 때
         */
        @Throws(InvalidInputException::class)
        fun entered(url: String?, title: String?, isPublic: Boolean) = ProfileLink(
            url = trimmedOrNull(url) ?: throw InvalidInputException("링크 주소를 입력해 주세요"),
            title = trimmedOrNull(title),
            isPublic = isPublic,
        )
    }
}
