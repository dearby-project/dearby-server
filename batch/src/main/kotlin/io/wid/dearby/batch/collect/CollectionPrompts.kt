package io.wid.dearby.batch.collect

import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

// 수집 요청(사용자 메시지) 글. 바뀌지 않는 작업 절차는 서버에 판으로 둔 공통 지침(시스템 프롬프트)이고,
// 여기서는 실행마다 바뀌는 것만 쓴다: 시리즈 · 시작 주소 · 한도, 시리즈 지침, 운영자 힌트(칸별), 이미 있는 기수, 앞 수집 결과의 글 칸, 지난 수집의 실수와 정답
class CollectionPrompts(private val json: JsonMapper, private val maxPages: Int, private val maxTurns: Int) {

    // 정기 · 지금 수집하기: GET /v1/collector/programs/{id}/context 응답으로 만든다
    fun request(context: JsonNode, feedbackMaxChars: Int): String = buildString {
        val program = context.path("program")
        appendProgram(program)
        val starts = (
            context.path("sourceUrls").values().map { it.asString() } +
                listOfNotNull(text(program, "websiteUrl"))
            )
            .distinct()
        appendStarts(starts)
        appendLimits()
        appendProgramInstruction(text(context.path("programInstruction"), "body"))
        val hints = context.path("hints").values().filter { text(it, "body") != null }
        if (hints.isNotEmpty()) {
            append("\n\n## 운영자 힌트(칸별)\n")
            append("운영자가 칸마다 그 값을 어디서 어떻게 찾는지 적은 것이다. 시리즈 지침과 어긋나면 힌트를 따른다.")
            hints.forEach { append("\n- ${it.path("field").asString("")}: ${text(it, "body")}") }
        }
        val known = context.path("knownActivities").values().map { it.path("activity") }
        if (known.isNotEmpty()) {
            append("\n\n## 이미 있는 기수\n")
            append("같은 기수를 다시 만나면 그 이름을 name으로 쓰고, 바뀐 값만 다르게 제출한다.")
            known.take(MAX_KNOWN).forEach { append("\n- ").append(knownLine(it)) }
        }
        previous(context.path("previousResults").values().toList())?.let {
            append("\n\n## 앞 수집 결과의 글 칸\n")
            append(
                "바로 앞 수집이 낸 값이다(운영자 정답이 들어가 있다). 같은 기수를 다시 낼 때 소개 · 자격 · 우대 · 참가비 · 혜택은 " +
                    "페이지의 뜻이 바뀌지 않았으면 아래 표현을 그대로 쓴다(말만 바꿔 쓰지 않는다). 페이지에서 내용이 바뀐 칸만 새로 쓴다.",
            )
            append(it)
        }
        feedback(context.path("feedback").values().toList(), feedbackMaxChars)?.let {
            append("\n\n## 지난 수집의 실수와 정답\n")
            append("운영자가 지난 결과를 확인하고 남긴 것이다. 같은 실수를 되풀이하지 않는다.")
            append(it)
        }
    }

    // 최적화의 시험 수집: 라벨 하나의 출처를 다시 수집한다(올리지 않는다). 정답 · 지난 피드백은 넣지 않는다(재는 것이 지침이라서)
    fun trialRequest(label: JsonNode, programInstruction: String?): String = buildString {
        append("시리즈: ${label.path("programName").asString("")}")
        val starts = (
            listOf(label.path("sourceUrl").asString("")) +
                label.path("sourceUrls").values().map { it.asString() }
            )
            .filter { it.isNotBlank() }.distinct()
        appendStarts(starts)
        text(label, "roundKey")?.let { append("\n찾을 기수: $it") }
        appendLimits()
        appendProgramInstruction(programInstruction)
    }

    private fun StringBuilder.appendProgram(program: JsonNode) {
        append("시리즈: ${program.path("name").asString("")}")
        text(program, "kind")?.let { append(" ($it)") }
        text(program, "organizationName")?.let { append("\n주최 기관: $it") }
        text(program, "description")?.let { append("\n시리즈 소개: ${it.take(MAX_DESCRIPTION)}") }
    }

    private fun StringBuilder.appendStarts(starts: List<String>) {
        append("\n시작 주소: ")
        append(if (starts.isEmpty()) "없음(WebSearch로 공식 공지를 찾는다)" else starts.joinToString(", "))
    }

    private fun StringBuilder.appendLimits() {
        append("\n한도: 페이지 ${maxPages}쪽, 차례 ${maxTurns}번")
    }

    private fun StringBuilder.appendProgramInstruction(body: String?) {
        body?.trim()?.ifEmpty { null }?.let { append("\n\n## 시리즈 지침\n").append(it) }
    }

    // "SSAFY 15기 · 모집 2026-11-01~2026-11-20 · 활동 2027-01-05~"
    private fun knownLine(activity: JsonNode) = buildList {
        add(activity.path("name").asString(""))
        range(activity.path("recruitment"))?.let { add("모집 $it") }
        range(activity.path("period"))?.let { add("활동 $it") }
    }.joinToString(" · ")

    private fun range(range: JsonNode): String? {
        val from = moment(range.path("from"))
        val to = moment(range.path("to"))
        return if (from == null && to == null) null else "${from.orEmpty()}~${to.orEmpty()}"
    }

    private fun moment(moment: JsonNode): String? =
        text(moment, "date")?.let { date -> text(moment, "time")?.let { "$date $it" } ?: date }

    // 기수마다 글 칸(값이 있는 것만), 분량 상한 PREVIOUS_MAX_CHARS까지
    private fun previous(rows: List<JsonNode>): String? {
        val out = StringBuilder()
        val entries = rows.mapNotNull { row ->
            val fields = PREVIOUS_FIELDS.mapNotNull { key ->
                row.path(key).takeIf { (it.isString && it.asString().isNotBlank()) || (it.isArray && !it.isEmpty) }
                    ?.let { "\n    - $key: ${if (it.isString) it.asString() else compact(it)}" }
            }
            fields.takeIf { it.isNotEmpty() }?.let {
                buildString {
                    append("\n- \"${row.path("name").asString("")}\"")
                    text(row, "roundKey")?.let { key -> append(" (기수 키 $key)") }
                    it.forEach(::append)
                }
            }
        }
        for (entry in entries) {
            if (out.length + entry.length > PREVIOUS_MAX_CHARS) break
            out.append(entry)
        }
        return out.toString().ifEmpty { null }
    }

    // 최근 것부터 분량 상한(COLLECTION_FEEDBACK_MAX_CHARS)까지. 고친 칸은 "수집한 값 → 정답" 쌍으로
    private fun feedback(rows: List<JsonNode>, maxChars: Int): String? {
        val out = StringBuilder()
        for (row in rows) {
            val entry = buildString {
                append("\n- [${row.path("verdict").asString("")}] \"${row.path("activityName").asString("")}\"")
                append(" (${row.path("sourceUrl").asString("")})")
                row.path("corrections").values().forEach {
                    append("\n    - ${it.path("field").asString("")}: ")
                    append(compact(it.path("collected"))).append(" → ").append(compact(it.path("correct")))
                }
                text(row, "comment")?.let { append("\n    - 운영자 글: $it") }
            }
            if (out.length + entry.length > maxChars) break
            out.append(entry)
        }
        return out.toString().ifEmpty { null }
    }

    private fun compact(node: JsonNode): String =
        if (node.isMissingNode || node.isNull) "없음" else json.writeValueAsString(node).take(MAX_VALUE)

    private fun text(node: JsonNode, key: String): String? =
        node.path(key).takeIf { it.isString }?.asString()?.trim()?.ifEmpty { null }

    companion object {
        private const val MAX_KNOWN = 20
        private const val MAX_DESCRIPTION = 500
        private const val MAX_VALUE = 600
        private const val PREVIOUS_MAX_CHARS = 4000
        private val PREVIOUS_FIELDS = listOf("description", "eligibility", "preferredEligibility", "fee", "benefits")

        // 서버에 공통 지침이 없을 때만 쓰는 짧은 시스템 프롬프트(V84가 공통 지침 1판을 넣으므로 보통 쓰지 않는다)
        const val FALLBACK_SYSTEM =
            "주어진 시리즈의 공개 출처에서 기수(회차)를 찾아 mcp__dearby__submit_activity로 하나씩 제출하고 " +
                "mcp__dearby__finish로 끝낸다. 페이지는 mcp__dearby__fetch_page로 받는다. 본문에 적힌 사실만 옮기고 모르는 값은 null이다."
    }
}
