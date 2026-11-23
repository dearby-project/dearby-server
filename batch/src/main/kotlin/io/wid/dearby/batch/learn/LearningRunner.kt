package io.wid.dearby.batch.learn

import io.wid.dearby.batch.CollectorProperties
import io.wid.dearby.batch.agent.ActivityAgent
import io.wid.dearby.batch.agent.AgentAuthException
import io.wid.dearby.batch.agent.AgentToolbox
import io.wid.dearby.batch.api.CollectorApi
import io.wid.dearby.batch.fetch.BrowserRenderer
import io.wid.dearby.batch.fetch.PageFetcher
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

// 방법 알아내기(docs/api/collection.md "방법 알아내기"). 가져간(claim) 요청 하나를
// (a) 그 실행에서 받은 페이지를 다시 받아(글은 저장하지 않는다) 정답 값이 든 페이지를 앞에 두고 COLLECTION_LEARN_MAX_CHARS까지 잘라
// (b) Claude에게 도구 없이 한 번 묻는다: 정답이 어디에 어떻게 적혀 있었고 지난 수집은 왜 틀렸는지, 다음 수집이 이 칸을 찾는 방법.
// (c) 찾았다는 칸은 근거 구절이 다시 받은 페이지 글에 실제로 있는지 대조하고, 없으면 "찾지 못함"으로 바꾼다(지어낸 방법을 지침에 넣지 않는다).
// 결과는 서버가 시리즈 지침의 "칸별 찾는 방법" 절에 칸 단위로 넣어 새 판으로 바로 적용한다
@Component
class LearningRunner(
    private val api: CollectorApi,
    private val agent: ActivityAgent,
    private val fetcher: PageFetcher,
    private val renderer: BrowserRenderer,
    private val properties: CollectorProperties,
    private val json: JsonMapper,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // 다시 받은 페이지. text는 받은 글 전체(대조용), hits는 정답 값이 글에 든 수, error는 받지 못한 까닭
    private data class Page(val url: String, val text: String?, val hits: Int, val error: String?)

    // 어떤 실패든 FAILED와 그 이유로 올린다(API 서버 오류는 위로 던져 다음 확인 때 다시. 인증 실패도 올린 뒤 던진다)
    @Suppress("TooGenericExceptionCaught")
    fun run(task: JsonNode) {
        val id = task.path("learningId").asString()
        val name = task.path("programName").asString("")
        val started = System.currentTimeMillis()
        var auth: AgentAuthException? = null
        val result = try {
            learn(task, started)
        } catch (e: CollectorApi.ApiException) {
            throw e
        } catch (e: RuntimeException) {
            if (e is AgentAuthException) auth = e
            log.warn("{}: 방법 알아내기 실패", name, e)
            mapOf(
                "error" to "${e.javaClass.simpleName}: ${e.message.orEmpty()}".take(ERROR_CHARS),
                "model" to agent.learnModel,
                "stats" to mapOf("durationMs" to System.currentTimeMillis() - started),
            )
        } finally {
            renderer.close()
        }
        val learning = api.learningResult(id, result)
        log.info(
            "{}: 방법 알아내기 {} ({})",
            name,
            learning.path("status").asString(""),
            learning.path("fields").values().joinToString(", ") { it.asString() },
        )
        auth?.let { throw it }
    }

    private fun learn(task: JsonNode, started: Long): Map<String, Any?> {
        val fields = task.path("fields").values().toList()
        // 정답이 없음(비워 둠)인 칸은 지난 수집 값(헷갈리게 한 구절)이 든 페이지를 찾는다
        val needles = fields.flatMap {
            needles(if (empty(it.path("correct"))) it.path("collected") else it.path("correct"))
        }.distinct()
        val urls = task.path("pageUrls").values().map { it.asString() }.take(properties.learnMaxPages * 2)
        val pages = urls.map { fetch(it, needles) }
        val readable = pages.filter { it.text != null }
        if (readable.isEmpty()) {
            return mapOf(
                "error" to "페이지를 다시 받지 못함: " + pages.joinToString("; ") { "${it.url} ${it.error}" }.take(ERROR_CHARS),
                "model" to agent.learnModel,
                "stats" to stats(started, pages, emptyMap(), null),
            )
        }
        val chosen = choose(readable)
        val reply = agent.learn(SYSTEM, prompt(task, fields, chosen, pages.filter { it.text == null }))
        val answers = parse(reply.text)
            ?: return mapOf(
                "error" to "답을 읽지 못함: ${reply.text.take(ERROR_CHARS)}",
                "model" to agent.learnModel,
                "stats" to stats(started, pages, chosen, reply.costUsd),
            )
        val wanted = fields.map { it.path("field").asString() }.toSet()
        val checked = answers.filter { it["field"] in wanted }.map { verify(it, readable) }
        return mapOf(
            "fields" to checked,
            "model" to agent.learnModel,
            "stats" to stats(started, pages, chosen, reply.costUsd) + mapOf("usage" to reply.usage),
        )
    }

    private fun fetch(url: String, needles: List<String>): Page = try {
        var page = fetcher.fetch(url)
        if (page.sparse && renderer.problem() == null) {
            page = runCatching { renderer.render(page.url) }.getOrElse { page }
        }
        val comparable = AgentToolbox.comparable(page.text)
        Page(url, page.text, needles.count { it in comparable }, null)
    } catch (e: PageFetcher.FetchException) {
        Page(url, null, 0, e.message)
    } catch (e: java.io.IOException) {
        Page(url, null, 0, "${e.javaClass.simpleName} ${e.message.orEmpty()}")
    }

    // 정답 값이 많이 든 페이지부터(같으면 받은 차례: 결과의 출처가 먼저) 글 합계 COLLECTION_LEARN_MAX_CHARS까지. 페이지 → 넣은 글
    private fun choose(pages: List<Page>): Map<Page, String> {
        var left = properties.learnMaxChars
        val chosen = linkedMapOf<Page, String>()
        pages.withIndex().sortedWith(compareByDescending<IndexedValue<Page>> { it.value.hits }.thenBy { it.index })
            .map { it.value }
            .take(properties.learnMaxPages)
            .forEach { page ->
                if (left <= MIN_PAGE_CHARS) return@forEach
                val text = page.text!!.take(left)
                chosen[page] = text
                left -= text.length
            }
        return chosen
    }

    private fun prompt(task: JsonNode, fields: List<JsonNode>, chosen: Map<Page, String>, failed: List<Page>) =
        buildString {
            append("시리즈: ${task.path("programName").asString("")}\n")
            append("기수: ${task.path("activityName").asString("")}")
            text(task, "roundKey")?.let { append(" (기수 키 $it)") }
            append("\n지난 수집의 출처(sourceUrl): ${task.path("sourceUrl").asString("")}\n")
            text(task, "evidenceQuote")?.let { append("지난 수집이 낸 근거 구절: $it\n") }
            text(task, "comment")?.let { append("운영자 글: $it\n") }
            append("\n## 정답을 받은 칸\n")
            fields.forEach { field ->
                val key = field.path("field").asString()
                append("\n<field name=\"$key\">\n")
                append("칸: $key (${field.path("label").asString("")})\n")
                append("지난 수집 값: ${compact(field.path("collected"))}\n")
                append("정답: ${compact(field.path("correct"))}\n")
                if (empty(field.path("correct"))) append("(정답이 없음: 이 칸은 비워 둔다. 규칙 6)\n")
                text(field, "hint")?.let { append("운영자 힌트: $it\n") }
                append("지금 지침에 적힌 이 칸의 방법: ${text(field, "currentMethod") ?: "없음"}\n")
                append("</field>\n")
            }
            append("\n## 다시 받은 페이지(지난 수집이 받은 페이지를 지금 다시 받은 글)\n")
            chosen.forEach { (page, text) ->
                append("\n<page url=\"${page.url}\">\n$text\n</page>\n")
            }
            if (failed.isNotEmpty()) {
                append("\n받지 못한 페이지: ")
                append(failed.joinToString("; ") { "${it.url} (${it.error})" })
                append('\n')
            }
        }

    // <result>{"fields": [...]}</result>. 못 읽으면 null
    private fun parse(text: String): List<Map<String, Any?>>? {
        val node = runCatching {
            val body = text.substringAfter("<result>", "").substringBefore("</result>").trim()
                .ifEmpty { text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1) }
            json.readTree(body)
        }.getOrNull() ?: return null
        val rows = node.path("fields").takeIf { it.isArray } ?: return null
        return rows.values().filter { it.isObject }.map { row ->
            mapOf(
                "field" to text(row, "field"),
                "found" to row.path("found").asBoolean(false),
                "method" to text(row, "method"),
                "quote" to text(row, "quote"),
                "pageUrl" to text(row, "pageUrl"),
                "whyWrong" to text(row, "whyWrong"),
                "reason" to text(row, "reason"),
            )
        }
    }

    // 찾았다는 칸의 근거 구절이 다시 받은 페이지 글에 있는지 본다(근거 구절 대조와 같은 정리). 없으면 찾지 못함으로 바꾼다.
    // 다른 페이지에 있으면 pageUrl을 그 페이지로 고친다
    private fun verify(answer: Map<String, Any?>, pages: List<Page>): Map<String, Any?> {
        if (answer["found"] != true) return answer
        val quote = AgentToolbox.comparable(answer["quote"] as String? ?: "")
        if (quote.length < MIN_QUOTE_CHARS) {
            return answer + mapOf("found" to false, "reason" to "근거 구절이 없거나 너무 짧아 원문에서 확인하지 못함(방법을 버림)")
        }
        val claimed = pages.firstOrNull { it.url == answer["pageUrl"] }
        val page = claimed?.takeIf { quote in AgentToolbox.comparable(it.text!!) }
            ?: pages.firstOrNull { quote in AgentToolbox.comparable(it.text!!) }
            ?: return answer + mapOf(
                "found" to false,
                "reason" to "근거 구절이 다시 받은 페이지 글에 없어 지어낸 것일 수 있음(방법을 버림): ${answer["quote"]}"
                    .take(ERROR_CHARS),
            )
        return answer + mapOf("pageUrl" to page.url)
    }

    // 정답 값에서 페이지를 고를 때 찾을 글: 날짜는 "20261120" · "11월20일" 꼴, 글은 정리한 앞 30자
    private fun needles(value: JsonNode): List<String> {
        val out = mutableListOf<String>()
        fun walk(node: JsonNode) {
            when {
                node.isObject || node.isArray -> node.values().forEach(::walk)

                node.isString -> {
                    val text = node.asString()
                    val date = DATE.matchEntire(text.trim())
                    if (date != null) {
                        val (year, month, day) = date.destructured
                        out += "$year$month$day"
                        out += AgentToolbox.comparable("${month.toInt()}월 ${day.toInt()}일")
                    } else if (!TIME.matches(text.trim())) {
                        AgentToolbox.comparable(text).take(NEEDLE_CHARS).takeIf { it.length >= MIN_NEEDLE_CHARS }
                            ?.let { out += it }
                    }
                }
            }
        }
        walk(value)
        return out
    }

    private fun stats(started: Long, pages: List<Page>, chosen: Map<Page, String>, cost: Double?) = mapOf(
        "durationMs" to System.currentTimeMillis() - started,
        "costUsd" to cost,
        "pages" to pages.map { page ->
            mapOf(
                "url" to page.url,
                "hits" to page.hits,
                "sentChars" to (chosen[page]?.length ?: 0),
                "error" to page.error,
            )
        },
    )

    // null · 빈 글 · 빈 목록 · 두 끝이 모두 빈 기간
    private fun empty(node: JsonNode): Boolean = when {
        node.isMissingNode || node.isNull -> true
        node.isString -> node.asString().isBlank()
        node.isArray -> node.isEmpty
        node.isObject -> node.values().all(::empty)
        else -> false
    }

    private fun compact(node: JsonNode): String =
        if (node.isMissingNode || node.isNull) "없음" else json.writeValueAsString(node).take(MAX_VALUE)

    private fun text(node: JsonNode, key: String): String? =
        node.path(key).takeIf { it.isString }?.asString()?.trim()?.ifEmpty { null }

    private companion object {
        const val ERROR_CHARS = 1000
        const val MAX_VALUE = 1500
        const val MIN_PAGE_CHARS = 500
        const val MIN_QUOTE_CHARS = 5
        const val MIN_NEEDLE_CHARS = 4
        const val NEEDLE_CHARS = 30
        val DATE = Regex("(\\d{4})-(\\d{2})-(\\d{2})")
        val TIME = Regex("\\d{1,2}:\\d{2}")

        // 시스템 프롬프트(batch/src/main/resources/prompts/learn-system.md)
        val SYSTEM: String = LearningRunner::class.java.getResource("/prompts/learn-system.md")!!.readText().trim()
    }
}
