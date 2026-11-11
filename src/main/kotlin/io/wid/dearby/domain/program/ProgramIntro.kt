package io.wid.dearby.domain.program

import io.wid.dearby.domain.InvalidInputException
import java.text.Normalizer

// 공개 범위(#117, 시안 ㉙-b2 · L②-b "공개 범위: 링크를 받은 사람만 · 링크"). 개설자만 보는 비공개는 두지 않는다
enum class ProgramVisibility {
    PUBLIC, // 발견(목록)에 바로 나온다(운영자 승인 없음, 2026-11-11 사용자 결정)
    LINK_ONLY, // 링크(id)로만 열린다. 목록 · 개수 · 검색에 나오지 않는다. 사용자가 여는 프로그램의 기본값
}

// 소개 세 칸(둘째 시안 L②-d, 모두 선택): 이런 분께 추천해요 · 미리 알면 좋아요 · 얻어 가는 것. 칸마다 글 줄 목록이고 비우면 상세에 묶음이 없다
data class ProgramIntro(val recommendedFor: List<String>, val goodToKnow: List<String>, val takeaways: List<String>) {
    init {
        listOf(
            recommendedFor to "recommendedFor",
            goodToKnow to "goodToKnow",
            takeaways to "takeaways",
        ).forEach { (lines, field) ->
            if (lines.size > MAX_LINES || !lines.all { isLine(it) }) {
                throw InvalidInputException("요청 값이 올바르지 않습니다: $field")
            }
        }
    }

    companion object {
        const val MAX_LINES = 10
        const val LINE_MAX_LENGTH = 100 // programs.recommended_for 등의 한 줄
        val NONE = ProgramIntro(emptyList(), emptyList(), emptyList())

        // 줄마다 앞뒤 공백을 지우고 조합형으로 맞춘다(빈 줄은 400)
        fun create(recommendedFor: List<String>, goodToKnow: List<String>, takeaways: List<String>) =
            ProgramIntro(recommendedFor.map(::clean), goodToKnow.map(::clean), takeaways.map(::clean))

        private fun clean(line: String) = Normalizer.normalize(line, Normalizer.Form.NFC).trim()

        private fun isLine(line: String) =
            line.isNotEmpty() && line.length <= LINE_MAX_LENGTH && line.none { it.isISOControl() }
    }
}
