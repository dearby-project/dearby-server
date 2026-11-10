package io.wid.dearby.domain.tag

import io.wid.dearby.domain.InvalidInputException
import java.text.Normalizer

// 태그 사전의 낱말 하나(docs/api/program.md "태그", #94). 프로그램에 붙이고(시안 ⑤의 태그 칩) 뒤 이슈의 분야 화면·팔로우·
// 필터 구성이 id로 가리킨다. 어느 태그가 발견의 "분야"인지는 태그가 아니라 필터 구성이 정한다(시안 ⑭).
// 다른 도메인을 참조하지 않는다. 불변이고 이름 규칙은 init이 보므로 copy로도 어길 수 없다(#35)
data class Tag(val id: TagId, val name: String) {
    init {
        val valid = name.isNotEmpty() &&
            name == name.trim() &&
            name.length <= NAME_MAX_LENGTH &&
            name.none { it.isISOControl() }
        if (!valid) throw InvalidInputException("요청 값이 올바르지 않습니다: name")
    }

    companion object {
        // 요청 DTO의 형식 검사도 이 값을 쓴다(인가보다 먼저 400)
        const val NAME_MAX_LENGTH = 30 // tags.name

        // 이름의 앞뒤 공백을 지운 태그. 새 태그의 id는 application이 정하고, 이름 바꾸기는 같은 id로 다시 만든다(칸이 이름 하나뿐이다)
        // 한글은 조합형(NFC)으로 맞춘다: 풀어 쓴 자모(NFD, macOS에서 붙여 넣은 글)가 같은 이름의 다른 태그로 들어가지 않게 한다
        fun create(id: TagId, name: String) = Tag(id, Normalizer.normalize(name, Normalizer.Form.NFC).trim())
    }
}
