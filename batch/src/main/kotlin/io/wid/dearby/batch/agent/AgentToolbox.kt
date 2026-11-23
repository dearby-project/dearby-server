package io.wid.dearby.batch.agent

import io.wid.dearby.batch.fetch.PageFetcher
import tools.jackson.databind.JsonNode

// 수집 에이전트의 도구(fetch_page · submit_activity · finish) 처리. Claude 실행 한 번마다 새로 만든다(1세대 AgentToolbox).
// 받기 실패 · 거절은 오류 결과(isError)로 돌려주고 던지지 않는다. 페이지 한도는 여기서 지킨다(모델이 지시를 어겨도)
class AgentToolbox(private val fetcher: PageFetcher, private val submitter: Submitter, private val maxPages: Int) {

    data class Result(val text: String, val isError: Boolean)

    // 제출 하나를 처리한다: 수집이면 업로드 API, 시험 수집(최적화)이면 모아 두기만
    fun interface Submitter {
        fun submit(input: JsonNode): Result
    }

    data class Call(val name: String, val url: String?, val result: String)

    val calls = mutableListOf<Call>()
    var pages = 0
        private set
    var submitted = 0 // 모양이 맞아 넘긴 제출 수(찾은 수)
        private set
    var rejected = 0 // 넘긴 제출 가운데 거절된 수
        private set
    var finished: String? = null // finish를 부르면 그 이유
        private set

    @Synchronized
    fun call(name: String, arguments: JsonNode): Result = when (name) {
        FETCH -> fetch(text(arguments, "url"))

        SUBMIT -> submit(arguments)

        FINISH -> {
            val reason = text(arguments, "reason").orEmpty()
            finished = reason
            record(FINISH, null, reason)
            Result("끝", false)
        }

        else -> Result("모르는 도구: $name", true)
    }

    private fun fetch(url: String?): Result {
        val result = when {
            url == null -> Result("url이 없음", true)

            pages >= maxPages -> Result("페이지 한도(${maxPages}쪽)에 닿아 더 받을 수 없음. 받은 페이지로 제출하고 finish하라", true)

            else -> {
                pages++
                try {
                    Result(pageResult(fetcher.fetch(url)), false)
                } catch (e: PageFetcher.FetchException) {
                    Result("받을 수 없음: ${e.message}", true)
                } catch (e: java.io.IOException) {
                    Result("받을 수 없음: ${e.javaClass.simpleName} ${e.message.orEmpty()}", true)
                }
            }
        }
        record(FETCH, url, if (result.isError) result.text else "받음")
        return result
    }

    private fun submit(arguments: JsonNode): Result {
        val sourceUrl = text(arguments, "sourceUrl")
        val activity = arguments.path("activity")
        val result = if (sourceUrl == null || !activity.isObject || text(activity, "name") == null) {
            Result("입력이 모양과 맞지 않음: sourceUrl과 activity.name은 꼭 있어야 한다", true)
        } else {
            submitted++
            submitter.submit(arguments).also { if (it.isError) rejected++ }
        }
        record(SUBMIT, sourceUrl, result.text)
        return result
    }

    private fun record(name: String, url: String?, result: String) {
        if (calls.size < MAX_RECORDED_CALLS) calls += Call(name, url, result.take(MAX_RECORDED_RESULT))
    }

    private fun text(arguments: JsonNode, key: String): String? =
        arguments.path(key).takeIf { it.isString }?.asString()?.trim()?.ifEmpty { null }

    companion object {
        const val SERVER = "dearby"
        const val FETCH = "fetch_page"
        const val SUBMIT = "submit_activity"
        const val FINISH = "finish"

        // 도구 결과로 보이는 본문 길이. 받은 페이지는 실행이 끝날 때까지 대화에 남는다
        private const val MAX_PAGE_CHARS = 40_000
        private const val MAX_LINKS = 200
        private const val MAX_RECORDED_CALLS = 80
        private const val MAX_RECORDED_RESULT = 300

        fun pageResult(page: PageFetcher.Page) = buildString {
            append("주소: ${page.url}")
            append("\n\n<page>\n${page.text.take(MAX_PAGE_CHARS)}\n</page>")
            if (page.links.isNotEmpty()) append("\n\n링크:\n${page.links.take(MAX_LINKS).joinToString("\n")}")
        }

        // MCP tools/list 모양(name · description · inputSchema)
        val DEFINITIONS: List<Map<String, Any>> = listOf(
            tool(
                FETCH,
                "공개 페이지를 받아 본문(태그를 뺀 글)과 링크 목록을 돌려준다. https만.",
                obj(mapOf("url" to string()), listOf("url")),
            ),
            tool(
                SUBMIT,
                "찾은 기수(회차) 하나를 제출한다. 서버가 형식 · 규칙 · 중복을 확인해 받거나 거절 이유를 돌려준다. " +
                    "거절되면 이유를 보고 고쳐서 다시 제출한다.",
                ToolSchemas.SUBMIT,
            ),
            tool(FINISH, "수집을 끝낸다.", obj(mapOf("reason" to string()), listOf("reason"))),
        )

        private fun tool(name: String, description: String, schema: Map<String, Any>) =
            mapOf("name" to name, "description" to description, "inputSchema" to schema)

        private fun string() = mapOf("type" to "string")

        private fun obj(properties: Map<String, Any>, required: List<String>) =
            mapOf("type" to "object", "properties" to properties, "required" to required)
    }
}
