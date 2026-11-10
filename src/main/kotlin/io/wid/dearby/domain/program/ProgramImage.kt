package io.wid.dearby.domain.program

import io.wid.dearby.domain.InvalidInputException

// 프로그램의 커버나 로고: 주소와 픽셀 크기. 크기는 화면이 저해상도 이미지를 가릴 때 쓴다(시안 ㉒: 커버의 짧은 변이 600px 미만이면
// 로고와 브랜드 색으로 바꾼다). 파일 저장(#37)이 붙기 전에는 관리자가 주소와 크기를 넣는다
data class ProgramImage(val url: String, val width: Int, val height: Int) {
    init {
        val valid = url.length <= URL_MAX_LENGTH &&
            URL.matches(url) &&
            width in 1..MAX_SIDE &&
            height in 1..MAX_SIDE
        if (!valid) throw InvalidInputException("이미지의 주소나 크기가 올바르지 않습니다")
    }

    companion object {
        // 요청 DTO의 형식 검사도 이 값을 쓴다(인가보다 먼저 400)
        const val URL_MAX_LENGTH = 500 // programs.cover_url·logo_url
        const val URL_PATTERN = "^https://[^\\s\\p{Cntrl}]+$" // 공백과 제어 문자(DB가 받지 않는 NUL 포함)가 없는 https 주소
        const val MAX_SIDE = 20_000L

        private val URL = Regex(URL_PATTERN)
    }
}
