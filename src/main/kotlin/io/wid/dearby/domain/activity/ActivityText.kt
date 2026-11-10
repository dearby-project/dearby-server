package io.wid.dearby.domain.activity

import io.wid.dearby.domain.InvalidInputException
import java.text.Normalizer

// 활동·일정·장소의 글 칸이 함께 쓰는 정리와 검사

// 저장할 모양으로 정리한 글: 한글을 조합형(NFC)으로 맞추고(풀어 쓴 자모로 붙여 넣은 글이 다른 글로 저장되지 않게) 앞뒤 공백을 지운다
internal fun cleaned(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC).trim()

// 정리된 한 줄 글: 비지 않고 앞뒤 공백이 없으며 줄바꿈 같은 제어 문자가 없다
internal fun isOneLine(text: String, maxLength: Int) = text.isNotEmpty() &&
    text == text.trim() &&
    text.length <= maxLength &&
    text.none { it.isISOControl() }

internal fun requireValid(valid: Boolean, field: String) {
    if (!valid) throw InvalidInputException("요청 값이 올바르지 않습니다: $field")
}

// 목록에 같은 값이 없는지(id, 대소문자를 맞춘 이름)
internal fun isDistinct(values: List<Any>) = values.distinct().size == values.size
