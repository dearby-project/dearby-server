package io.wid.dearby.domain.collection

// 시리즈 지침 안의 "칸별 찾는 방법" 절(docs/api/collection.md "새 판의 짜임"). 방법 알아내기는 지침 전체를 다시 쓰지 않고
// 이 절의 칸 하나(### <칸 이름>)만 더하거나 갈아 끼운다. 절 밖의 글(운영자 · 최적화가 쓴 것)과 다른 칸의 방법은 그대로 둔다.
//
//   ## 칸별 찾는 방법
//   (안내 한 줄)
//
//   ### recruitment (모집 기간)
//   방법 글…
//   - 근거: https://… "원문 구절" (2026-11-24 알아냄)
//
// 절은 "## 칸별 찾는 방법" 줄부터 다음 "## " 제목(또는 끝)까지다. 칸은 "### " 뒤 첫 낱말이 칸 이름(CollectedField.key)인 소제목부터 다음 "### "까지다
object FieldMethods {

    const val SECTION_TITLE = "## 칸별 찾는 방법"
    private const val SECTION_NOTE =
        "(방법 알아내기가 운영자의 정답으로 칸마다 더하거나 갈아 끼우는 절이다. 이 절의 방법이 위의 일반 규칙보다 앞선다. " +
            "운영자가 고쳐도 되지만 \"### 칸 이름\" 소제목은 그대로 둔다)"

    // 방법 글 하나의 길이 상한(근거 줄 제외)
    const val METHOD_MAX_LENGTH = 1200
    private const val QUOTE_MAX_LENGTH = 200

    val LABELS: Map<CollectedField, String> = mapOf(
        CollectedField.NAME to "기수 이름",
        CollectedField.RECRUITMENT to "모집 기간",
        CollectedField.PERIOD to "활동 기간",
        CollectedField.PLACE to "장소",
        CollectedField.APPLY_URL to "신청 링크",
        CollectedField.OFFICIAL_URL to "공식 안내 링크",
        CollectedField.DESCRIPTION to "소개",
        CollectedField.ELIGIBILITY to "자격",
        CollectedField.PREFERRED_ELIGIBILITY to "우대 자격",
        CollectedField.FEE to "참가비",
        CollectedField.BENEFITS to "혜택",
        CollectedField.SCHEDULES to "일정",
        CollectedField.TIMETABLE to "시간표",
    )

    data class Method(val field: CollectedField, val text: String, val pageUrl: String?, val quote: String?)

    // body(지금 판, 없으면 null)에 칸별 방법을 넣은 새 본문. 같은 칸의 방법이 있으면 그것만 바꾼다
    fun merge(body: String?, methods: List<Method>, learnedOn: String): String {
        val lines = body?.replace("\r\n", "\n")?.trimEnd()?.lines().orEmpty().toMutableList()
        if (lines.size == 1 && lines[0].isBlank()) lines.clear()
        var start = lines.indexOfFirst { it.trim() == SECTION_TITLE }
        if (start < 0) {
            if (lines.isNotEmpty()) lines += ""
            start = lines.size
            lines += listOf(SECTION_TITLE, SECTION_NOTE)
        }
        methods.forEach { method -> replaceField(lines, start, method, learnedOn) }
        return lines.joinToString("\n").trim()
    }

    // 지금 본문에 적힌 칸의 방법(방법 알아내기 요청에 "지금 지침의 방법"으로 넘긴다). 없으면 null
    fun methodOf(body: String?, field: CollectedField): String? {
        val lines = body?.replace("\r\n", "\n")?.lines() ?: return null
        val start = lines.indexOfFirst { it.trim() == SECTION_TITLE }
        if (start < 0) return null
        val end = sectionEnd(lines, start)
        val from = (start + 1 until end).firstOrNull { fieldOf(lines[it]) == field } ?: return null
        val to = (from + 1 until end).firstOrNull { lines[it].startsWith("### ") } ?: end
        return lines.subList(from + 1, to).joinToString("\n").trim().ifEmpty { null }
    }

    private fun replaceField(lines: MutableList<String>, start: Int, method: Method, learnedOn: String) {
        val end = sectionEnd(lines, start)
        val block = block(method, learnedOn)
        val from = (start + 1 until end).firstOrNull { fieldOf(lines[it]) == method.field }
        if (from == null) {
            // 절 끝(다음 ## 제목 앞)에 더한다. 앞 칸과 빈 줄 하나로 나눈다
            var at = end
            while (at > start + 1 && lines[at - 1].isBlank()) at--
            val trailing = if (at == end && end < lines.size) listOf("") else emptyList()
            lines.addAll(at, listOf("") + block + trailing)
            return
        }
        var to = (from + 1 until end).firstOrNull { lines[it].startsWith("### ") } ?: end
        while (to > from + 1 && lines[to - 1].isBlank()) to--
        repeat(to - from) { lines.removeAt(from) }
        lines.addAll(from, block)
    }

    private fun block(method: Method, learnedOn: String): List<String> {
        val evidence = buildString {
            append("- 근거: ")
            append(method.pageUrl ?: "받은 페이지")
            method.quote?.let { append(" \"").append(clean(it).replace('\n', ' ').take(QUOTE_MAX_LENGTH)).append('"') }
            append(" ($learnedOn 알아냄)")
        }
        return listOf("### ${method.field.key} (${LABELS[method.field]})") +
            clean(method.text).take(METHOD_MAX_LENGTH).trim().lines() +
            evidence
    }

    // 방법 글 안의 제목 표시(#)는 지운다(절 · 칸의 짜임을 깨지 않게)
    private fun clean(text: String): String =
        text.replace("\r\n", "\n").lines().joinToString("\n") { it.replace(HEADING, "") }.trim()

    private fun sectionEnd(lines: List<String>, start: Int): Int =
        (start + 1 until lines.size).firstOrNull { lines[it].startsWith("## ") } ?: lines.size

    private fun fieldOf(line: String): CollectedField? {
        if (!line.startsWith("### ")) return null
        return CollectedField.ofKey(line.removePrefix("### ").trim().substringBefore(' '))
    }

    private val HEADING = Regex("^\\s*#{1,6}\\s+")
}
