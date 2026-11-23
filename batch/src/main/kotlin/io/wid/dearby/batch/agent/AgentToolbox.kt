package io.wid.dearby.batch.agent

import io.wid.dearby.batch.fetch.BrowserRenderer
import io.wid.dearby.batch.fetch.PageFetcher
import tools.jackson.databind.JsonNode
import java.text.Normalizer

// 수집 에이전트의 도구(fetch_page · submit_activity · finish) 처리. Claude 실행 한 번마다 새로 만든다(1세대 AgentToolbox).
// 받기 실패 · 거절은 오류 결과(isError)로 돌려주고 던지지 않는다. 페이지 한도는 여기서 지킨다(모델이 지시를 어겨도).
// 본문이 거의 빈 페이지는 renderer가 있으면 브라우저로 다시 그린다(페이지 한 쪽으로 센다).
// 근거 구절 대조(docs/api/collection.md "근거 구절 대조", 1세대 ActivityVerifier): 제출의 evidenceQuote가 이번 실행에서 받은 sourceUrl 페이지
// 글에 있는지 본다(공백 · 구두점 · 대소문자 차이는 무시). 없으면 처음 한 번은 올리지 않고 Claude에게 고쳐 다시 내게 하고, 같은 기수가 또 맞지
// 않으면 "근거 미확인"(evidenceVerified = false)으로 올린다(서버는 확인 없이 공개여도 운영자 확인을 기다리게 한다)
class AgentToolbox(
    private val fetcher: PageFetcher,
    private val submitter: Submitter,
    private val maxPages: Int,
    private val renderer: BrowserRenderer? = null,
) : McpTools {

    override val definitions: List<Map<String, Any>> get() = DEFINITIONS

    data class Result(val text: String, val isError: Boolean)

    // 제출 하나를 처리한다: 수집이면 업로드 API, 시험 수집(최적화)이면 모아 두기만. evidenceVerified는 근거 구절 대조 결과
    fun interface Submitter {
        fun submit(input: JsonNode, evidenceVerified: Boolean): Result
    }

    data class Call(val name: String, val url: String?, val result: String)

    val calls = mutableListOf<Call>()
    var pages = 0
        private set
    var rendered = 0 // 브라우저로 그린 페이지 수
        private set
    var submitted = 0 // 모양이 맞아 넘긴 제출 수(찾은 수)
        private set
    var rejected = 0 // 넘긴 제출 가운데 거절된 수
        private set
    var finished: String? = null // finish를 부르면 그 이유
        private set

    // 근거 구절 대조: 맞음 · 미확인으로 올림 · 다시 내게 함(올리지 않음)
    private var evidenceVerified = 0
    private var evidenceUnverified = 0
    private var evidenceRetried = 0

    private val texts = mutableMapOf<String, String>() // 받은 페이지 주소(요청한 것 · 리다이렉트 뒤) → 견주는 글
    private val retried = mutableSetOf<String>() // 근거를 다시 내게 한 기수

    @Synchronized
    override fun call(name: String, arguments: JsonNode): Result = when (name) {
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

    // 근거 구절 대조 기록(실행 stats의 evidence)
    fun evidenceStats() = mapOf(
        "verified" to evidenceVerified,
        "unverified" to evidenceUnverified,
        "retried" to evidenceRetried,
    )

    private fun fetch(url: String?): Result {
        val result = when {
            url == null -> Result("url이 없음", true)

            pages >= maxPages -> Result("페이지 한도(${maxPages}쪽)에 닿아 더 받을 수 없음. 받은 페이지로 제출하고 finish하라", true)

            else -> {
                pages++
                try {
                    val page = load(url)
                    remember(url, page)
                    Result(pageResult(page), false)
                } catch (e: PageFetcher.FetchException) {
                    Result("받을 수 없음: ${e.message}", true)
                } catch (e: java.io.IOException) {
                    Result("받을 수 없음: ${e.javaClass.simpleName} ${e.message.orEmpty()}", true)
                }
            }
        }
        val recorded = when {
            result.isError -> result.text
            result.text.contains(RENDERED_MARK) -> "받음(렌더링)"
            else -> "받음"
        }
        record(FETCH, url, recorded)
        return result
    }

    // 본문이 거의 비었고 렌더링을 쓸 수 있으면 브라우저로 그린다. 그리지 못하면 받은 그대로(덧붙인 데이터 포함)에 까닭을 단다
    private fun load(url: String): PageFetcher.Page {
        val page = fetcher.fetch(url)
        if (!page.sparse || renderer == null) return page
        return try {
            renderer.render(page.url).also { rendered++ }
        } catch (e: PageFetcher.FetchException) {
            page.copy(text = page.text + "\n\n(${e.message})")
        }
    }

    private fun remember(url: String, page: PageFetcher.Page) {
        val text = comparable(page.text)
        texts[key(url)] = text
        texts[key(page.url)] = text
    }

    private fun submit(arguments: JsonNode): Result {
        val sourceUrl = text(arguments, "sourceUrl")
        val activity = arguments.path("activity")
        val result = if (sourceUrl == null || !activity.isObject || text(activity, "name") == null) {
            Result("입력이 모양과 맞지 않음: sourceUrl과 activity.name은 꼭 있어야 한다", true)
        } else {
            val problem = evidenceProblem(sourceUrl, text(arguments, "evidenceQuote"))
            val round = (text(arguments, "roundKey") ?: text(activity, "name")!!).lowercase()
            when {
                problem == null -> {
                    evidenceVerified++
                    upload(arguments, true)
                }

                retried.add(round) -> {
                    evidenceRetried++
                    Result(
                        "올리지 않음: $problem. sourceUrl 페이지 본문에서 기수를 보여 주는 10~200자를 그대로 복사해 evidenceQuote로 " +
                            "다시 제출하라(sourceUrl은 fetch_page로 받은 주소). 다시 맞지 않으면 '근거 미확인'으로 운영자 확인을 기다린다",
                        true,
                    )
                }

                else -> {
                    evidenceUnverified++
                    upload(arguments, false).let {
                        if (it.isError) it else it.copy(text = it.text + "\n근거 미확인: $problem")
                    }
                }
            }
        }
        record(SUBMIT, sourceUrl, result.text)
        return result
    }

    private fun upload(arguments: JsonNode, evidenceVerified: Boolean): Result {
        submitted++
        return submitter.submit(arguments, evidenceVerified).also { if (it.isError) rejected++ }
    }

    // 근거 구절이 sourceUrl 페이지 글에 없는 까닭. 있으면 null
    private fun evidenceProblem(sourceUrl: String, quote: String?): String? {
        val wanted = quote?.let(::comparable).orEmpty()
        if (wanted.length < MIN_QUOTE_CHARS) return "근거 구절(evidenceQuote)이 없거나 너무 짧음"
        val page = texts[key(sourceUrl)]
        if (page != null && wanted in page) return null
        val elsewhere = texts.entries.firstOrNull { wanted in it.value }?.key
        return when {
            elsewhere != null -> "근거 구절은 다른 받은 페이지($elsewhere)에 있음. sourceUrl을 그 주소로"
            page == null -> "sourceUrl($sourceUrl)은 이번 실행에서 받은 페이지가 아님"
            else -> "근거 구절이 sourceUrl 페이지 본문에 없음"
        }
    }

    // 이번 실행에서 이 주소(요청한 것이나 리다이렉트 뒤)를 받았는지(수집 대상 찾기: 공식 사이트를 확인했는지)
    @Synchronized
    fun fetched(url: String): Boolean = texts.containsKey(key(url))

    // 근거 구절이 이번 실행에서 받은 페이지 글 어디에 있는지: url 페이지에 있으면 url, 다른 받은 페이지에 있으면 그 주소, 없거나 너무 짧으면 null
    @Synchronized
    fun locate(url: String?, quote: String?): String? {
        val wanted = quote?.let(::comparable).orEmpty()
        if (wanted.length < MIN_QUOTE_CHARS) return null
        if (url != null && texts[key(url)]?.contains(wanted) == true) return url
        return texts.entries.firstOrNull { wanted in it.value }?.key
    }

    @Synchronized
    fun record(name: String, url: String?, result: String) {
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
        private const val MIN_QUOTE_CHARS = 5 // 정리한 뒤의 글자 수
        private const val RENDERED_MARK = "(브라우저로 그린 본문)"

        // 견주는 글: 호환 정규화(NFKC) · 소문자로 바꾸고 글자와 숫자만 남긴다(공백 · 줄바꿈 · 구두점 · 따옴표 · 기호 차이를 무시한다)
        fun comparable(text: String): String =
            Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase().filter(Char::isLetterOrDigit)

        // 받은 주소와 제출 주소를 맞출 때: 조각(#…)과 끝의 /를 뺀다
        private fun key(url: String) = url.trim().substringBefore('#').trimEnd('/')

        fun pageResult(page: PageFetcher.Page) = buildString {
            append("주소: ${page.url}")
            if (page.rendered) append(" $RENDERED_MARK")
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
                "찾은 기수(회차) 하나를 제출한다. evidenceQuote는 sourceUrl 페이지 본문에서 그대로 복사한 구절이어야 한다(배치가 대조한다). " +
                    "서버가 형식 · 규칙 · 중복을 확인해 받거나 거절 이유를 돌려준다. 거절되면 이유를 보고 고쳐서 다시 제출한다.",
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
