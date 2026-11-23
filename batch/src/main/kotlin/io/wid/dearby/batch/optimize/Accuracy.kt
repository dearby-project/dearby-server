package io.wid.dearby.batch.optimize

import tools.jackson.databind.JsonNode
import java.text.Normalizer

// 다시 수집한 값과 정답 라벨의 칸별 견주기(docs/api/collection.md "지침 최적화" 3(a)).
// 날짜는 날짜 · 시각을 정리해 같아야 맞고, 목록은 줄마다 정리해 같은 모임이면, 글은 정리 뒤 같거나 비슷하면(문자 2-gram Dice 0.85 이상) 맞다.
// 둘 다 값이 없는 칸은 세지 않는다
object Accuracy {

    val FIELDS = listOf(
        "name", "recruitment", "period", "place", "applyUrl", "officialUrl", "description",
        "eligibility", "preferredEligibility", "fee", "benefits", "schedules", "timetable",
    )
    private val TEXT_FIELDS = setOf("name", "applyUrl", "officialUrl", "description", "fee")
    private val LIST_FIELDS = setOf("eligibility", "preferredEligibility", "benefits")
    private const val SIMILAR = 0.85
    private const val SCALE = 10_000.0
    private val WHITESPACE = Regex("\\s+")

    // 라벨 하나의 칸별 결과: 견준 칸 → 맞았는지
    fun compare(truth: JsonNode, collected: JsonNode?): Map<String, Boolean> = FIELDS.mapNotNull { field ->
        val want = normalized(truth, field)
        val got = collected?.let { normalized(it, field) }
        when {
            want == null && got == null -> null
            want == null || got == null -> field to false
            else -> field to matches(field, want, got)
        }
    }.toMap()

    // 다시 수집한 결과 가운데 정답과 이름이 가장 비슷한 것. 없으면 null(모든 칸이 틀림)
    fun bestMatch(truth: JsonNode, candidates: List<JsonNode>): JsonNode? {
        val name = text(truth.path("name").asString("")) ?: return candidates.firstOrNull()
        return candidates.maxByOrNull { dice(name, text(it.path("name").asString("")).orEmpty()) }
    }

    // 여러 라벨의 칸별 결과를 모아 일치율 모양({overall, fields, count})으로
    fun summarize(results: List<Map<String, Boolean>>): Map<String, Any> {
        val compared = results.sumOf { it.size }
        val correct = results.sumOf { r -> r.values.count { it } }
        val fields = FIELDS.mapNotNull { field ->
            val values = results.mapNotNull { it[field] }
            if (values.isEmpty()) null else field to round(values.count { it }.toDouble() / values.size)
        }.toMap()
        return mapOf(
            "overall" to if (compared == 0) 0.0 else round(correct.toDouble() / compared),
            "fields" to fields,
            "count" to results.size,
        )
    }

    private fun round(value: Double) = Math.round(value * SCALE) / SCALE

    private fun matches(field: String, want: Any, got: Any): Boolean = when (field) {
        in TEXT_FIELDS -> similar(want as String, got as String)

        "place" -> (want as List<*>).zip(got as List<*>).all { (a, b) ->
            if (a == null || b == null) a == b else similar(a as String, b as String)
        }

        else -> want == got
    }

    private fun similar(a: String, b: String) = a == b || dice(a, b) >= SIMILAR

    fun normalized(activity: JsonNode, field: String): Any? {
        val node = activity.path(field)
        return when (field) {
            in TEXT_FIELDS -> text(node.takeIf { it.isString }?.asString())

            "recruitment", "period" -> range(node)

            "place" -> listOf("name", "address", "short").map {
                text(node.path(it).takeIf { v -> v.isString }?.asString())
            }
                .takeIf { values -> values.any { it != null } }

            in LIST_FIELDS -> node.values().mapNotNull {
                text(it.takeIf { v -> v.isString }?.asString())
            }.toSet().ifEmpty { null }

            "schedules" -> node.values().map { schedule(it) }.toSet().ifEmpty { null }

            // 시간표는 너그럽게: 블록 · 트랙 · 시작 · 끝이 같으면 제목이 조금 달라도 같은 항목(서버의 "앞 결과와 견줌"과 같다)
            "timetable" -> node.values().map { timetableItem(it) }.toSet().ifEmpty { null }

            else -> null
        }
    }

    private fun schedule(node: JsonNode): List<String?> = listOf(
        node.path("phase").asString(""),
        text(node.path("title").asString("")),
        moment(node.path("from")),
        moment(node.path("to")),
        text(node.path("dateLabel").takeIf { it.isString }?.asString()),
    )

    private fun timetableItem(node: JsonNode): List<String?> = listOf(
        letters(node.path("schedule").takeIf { it.isString }?.asString()),
        letters(node.path("track").takeIf { it.isString }?.asString()),
        moment(node.path("start")),
        moment(node.path("end")),
    )

    private fun letters(value: String?): String? = value?.let { Normalizer.normalize(it, Normalizer.Form.NFKC) }
        ?.lowercase()?.filter(Char::isLetterOrDigit)?.ifEmpty { null }

    private fun range(node: JsonNode): String? {
        val from = moment(node.path("from"))
        val to = moment(node.path("to"))
        return if (from == null && to == null) null else "${from.orEmpty()}~${to.orEmpty()}"
    }

    // "2026-11-01 09:00". 시각은 두 자리 시 · 분으로 맞추고 초는 버린다
    private fun moment(node: JsonNode): String? {
        val date = text(node.path("date").takeIf { it.isString }?.asString()) ?: return null
        val time = text(node.path("time").takeIf { it.isString }?.asString())?.let { raw ->
            val parts = raw.split(":")
            if (parts.size >= 2) "${parts[0].padStart(2, '0')}:${parts[1].padStart(2, '0')}" else raw
        }
        return if (time == null) date else "$date $time"
    }

    fun text(value: String?): String? = value?.let { Normalizer.normalize(it, Normalizer.Form.NFC) }
        ?.replace(WHITESPACE, " ")?.trim()?.ifEmpty { null }

    // 문자 2-gram Dice 계수(공백을 빼고 소문자로)
    fun dice(a: String, b: String): Double {
        val x = bigrams(a)
        val y = bigrams(b)
        if (x.isEmpty() || y.isEmpty()) return if (a.equals(b, ignoreCase = true)) 1.0 else 0.0
        val counts = y.groupingBy { it }.eachCount().toMutableMap()
        var common = 0
        x.forEach { gram ->
            val left = counts[gram] ?: 0
            if (left > 0) {
                common++
                counts[gram] = left - 1
            }
        }
        return 2.0 * common / (x.size + y.size)
    }

    private fun bigrams(value: String): List<String> {
        val compact = value.lowercase().replace(WHITESPACE, "")
        return (0 until compact.length - 1).map { compact.substring(it, it + 2) }
    }
}
