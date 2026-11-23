package io.wid.dearby.batch.agent

import tools.jackson.databind.JsonNode

// 수집 대상 찾기의 도구(fetch_page · submit_candidate · finish, docs/api/collection.md "수집 대상 찾기"). Claude 실행 한 번마다 새로 만든다.
// 페이지 받기 · 한도 · 근거 대조용 글은 AgentToolbox(pages)를 그대로 쓴다(수집과 같은 SSRF 규칙 · 렌더링).
// 제출은 두 가지를 본다(지어낸 후보를 막기 위해):
//   1. 공식 사이트(websiteUrl)를 이번 실행에서 fetch_page로 받았는지. 받지 않았으면 올리지 않고 받아 확인하라고 돌려준다(공식 사이트를 확인하지 못한 후보는 내지 않는다)
//   2. 근거 구절이 받은 페이지 글에 있는지(수집의 근거 구절 대조와 같은 정리). 하나도 맞지 않으면 처음 한 번은 올리지 않고 다시 내게 하고,
//      같은 후보가 또 맞지 않으면 "근거 미확인"(evidenceVerified = false)으로 올린다
class DiscoveryToolbox(private val pages: AgentToolbox, private val submitter: Submitter) : McpTools {

    // 후보 하나를 서버에 올린다. evidence는 대조 결과(verified)를 단 근거 목록
    fun interface Submitter {
        fun submit(input: JsonNode, evidence: List<Map<String, Any?>>, evidenceVerified: Boolean): AgentToolbox.Result
    }

    var submitted = 0 // 서버에 넘긴 제출 수
        private set
    var rejected = 0 // 넘긴 제출 가운데 서버가 거절한 수
        private set
    val outcomes = mutableMapOf<String, Int>() // 서버의 결과(NEW · LINKED · KNOWN · DISMISSED)별 수

    private var verified = 0
    private var unverified = 0
    private var retried = 0
    private val retriedNames = mutableSetOf<String>()

    override val definitions: List<Map<String, Any>> = listOf(
        AgentToolbox.DEFINITIONS.first { it["name"] == AgentToolbox.FETCH },
        mapOf(
            "name" to SUBMIT,
            "description" to "찾은 시리즈 후보 하나를 제출한다. websiteUrl은 fetch_page로 받아 확인한 공식 사이트여야 하고, " +
                "evidence의 quote는 받은 페이지 본문에서 그대로 복사한 구절이어야 한다(배치가 대조한다). " +
                "서버가 이미 있는 시리즈 · 후보와 같은지 판정해 결과를 돌려준다. 요청의 '이미 있는 시리즈'와 같은 시리즈면 " +
                "existingProgramId에 그 id를 넣는다.",
            "inputSchema" to SCHEMA,
        ),
        AgentToolbox.DEFINITIONS.first { it["name"] == AgentToolbox.FINISH },
    )

    fun evidenceStats() = mapOf("verified" to verified, "unverified" to unverified, "retried" to retried)

    @Synchronized
    override fun call(name: String, arguments: JsonNode): AgentToolbox.Result = when (name) {
        SUBMIT -> submit(arguments)
        AgentToolbox.FETCH, AgentToolbox.FINISH -> pages.call(name, arguments)
        else -> AgentToolbox.Result("모르는 도구: $name", true)
    }

    private fun submit(arguments: JsonNode): AgentToolbox.Result {
        val name = text(arguments, "name")
        val website = text(arguments, "websiteUrl")
        val result = when {
            name == null || website == null || text(arguments, "kind") == null ->
                AgentToolbox.Result("입력이 모양과 맞지 않음: name · kind · websiteUrl은 꼭 있어야 한다", true)

            !pages.fetched(website) -> AgentToolbox.Result(
                "올리지 않음: 공식 사이트($website)를 이번 실행에서 fetch_page로 받지 않았다. 받아서 이 시리즈의 공식 사이트인지 확인한 뒤 " +
                    "다시 제출하라. 받을 수 없거나 공식 사이트가 아니면 이 후보는 내지 않는다",
                true,
            )

            else -> checked(arguments, name)
        }
        pages.record(SUBMIT, website, result.text)
        return result
    }

    // 근거마다 받은 페이지 글과 대조한다. 하나라도 맞으면 확인함으로 올린다
    private fun checked(arguments: JsonNode, name: String): AgentToolbox.Result {
        val evidence = arguments.path("evidence").values().filter { it.isObject }.map { item ->
            val url = text(item, "url")
            val quote = text(item, "quote")
            val found = pages.locate(url, quote)
            mapOf("url" to (found ?: url), "quote" to quote, "verified" to (found != null))
        }.filter { it["url"] != null && it["quote"] != null }
        if (evidence.isEmpty()) {
            return AgentToolbox.Result("입력이 모양과 맞지 않음: evidence에 {url, quote}가 하나 이상 있어야 한다", true)
        }
        val ok = evidence.any { it["verified"] == true }
        return when {
            ok -> {
                verified++
                upload(arguments, evidence, true)
            }

            retriedNames.add(name.lowercase()) -> {
                retried++
                AgentToolbox.Result(
                    "올리지 않음: 근거 구절이 이번 실행에서 받은 페이지 본문에 없다. 이 시리즈를 보여 주는 구절(10~200자)을 " +
                        "fetch_page로 받은 페이지 본문에서 그대로 복사해 evidence로 다시 제출하라(url은 그 페이지 주소). " +
                        "다시 맞지 않으면 '근거 미확인'으로 운영자 확인을 기다린다",
                    true,
                )
            }

            else -> {
                unverified++
                upload(arguments, evidence, false).let {
                    if (it.isError) it else it.copy(text = it.text + "\n근거 미확인: 근거 구절이 받은 페이지 본문에 없음")
                }
            }
        }
    }

    private fun upload(arguments: JsonNode, evidence: List<Map<String, Any?>>, ok: Boolean): AgentToolbox.Result {
        submitted++
        return submitter.submit(arguments, evidence, ok).also { if (it.isError) rejected++ }
    }

    // 서버 결과 하나를 센다(DiscoveryRunner가 부른다)
    fun count(outcome: String) {
        outcomes[outcome] = (outcomes[outcome] ?: 0) + 1
    }

    private fun text(node: JsonNode, key: String): String? =
        node.path(key).takeIf { it.isString }?.asString()?.trim()?.ifEmpty { null }

    companion object {
        const val SUBMIT = "submit_candidate"

        private val KINDS = listOf(
            "BOOTCAMP", "CLUB", "CONTEST", "HACKATHON", "STUDY", "OTHER", "CONFERENCE", "MEETUP", "LECTURE", "WORKSHOP",
        )

        private val SCHEMA: Map<String, Any> = mapOf(
            "type" to "object",
            "properties" to mapOf(
                "name" to mapOf("type" to "string", "description" to "시리즈 이름(회차 · 연도 없이, 예: '카카오테크 부트캠프')"),
                "kind" to mapOf("type" to "string", "enum" to KINDS),
                "websiteUrl" to mapOf("type" to "string", "description" to "공식 사이트(https, fetch_page로 받은 주소)"),
                "description" to mapOf("type" to "string", "description" to "한 줄 설명(200자까지)"),
                "recurring" to mapOf("type" to "boolean", "description" to "해마다 · 기수마다 되풀이되는 시리즈인지"),
                "existingProgramId" to mapOf(
                    "type" to "string",
                    "description" to "요청의 '이미 있는 시리즈'와 같은 시리즈면(이름이 조금 달라도) 그 시리즈의 id. 아니면 넣지 않는다",
                ),
                "evidence" to mapOf(
                    "type" to "array",
                    "items" to mapOf(
                        "type" to "object",
                        "properties" to mapOf(
                            "url" to mapOf("type" to "string"),
                            "quote" to mapOf("type" to "string", "description" to "그 페이지 본문에서 그대로 복사한 구절"),
                        ),
                        "required" to listOf("url", "quote"),
                    ),
                ),
            ),
            "required" to listOf("name", "kind", "websiteUrl", "evidence"),
        )
    }
}
