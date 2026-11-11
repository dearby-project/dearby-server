package io.wid.dearby.adaptor.logo

// robots.txt(#176 로고 자동 받기). 우리 이름(DearbyLogoBot)의 묶음이 있으면 그것을, 없으면 *의 묶음을 따른다. 규칙은 가장 긴 것이 이기고
// 길이가 같으면 허용이 이긴다(RFC 9309). 경로의 *는 아무 글자, 끝의 $는 경로 끝이다. Crawl-delay가 있으면 그 초를 간격으로 쓴다
class Robots private constructor(private val rules: List<Rule>, val crawlDelaySeconds: Long?) {

    private class Rule(val allow: Boolean, val pattern: String) {
        private val regex = Regex(
            "^" + pattern.removeSuffix("$").split("*").joinToString(".*") { Regex.escape(it) } +
                if (pattern.endsWith("$")) "$" else "",
        )

        fun matches(path: String) = regex.containsMatchIn(path)
    }

    fun allows(pathAndQuery: String): Boolean {
        val matched = rules.filter { it.pattern.isNotEmpty() && it.matches(pathAndQuery) }
        val best = matched.maxWithOrNull(compareBy<Rule> { it.pattern.length }.thenBy { it.allow }) ?: return true
        return best.allow
    }

    companion object {
        val ALLOW_ALL = Robots(emptyList(), null)
        val DENY_ALL = Robots(listOf(Rule(false, "/")), null)

        fun parse(text: String, agent: String): Robots {
            val groups = mutableListOf<Pair<MutableList<String>, MutableList<Pair<String, String>>>>()
            var collectingAgents = false
            text.lineSequence().map { it.substringBefore('#').trim() }.filter { ':' in it }.forEach { line ->
                val name = line.substringBefore(':').trim().lowercase()
                val value = line.substringAfter(':').trim()
                if (name == "user-agent") {
                    if (!collectingAgents) groups += mutableListOf<String>() to mutableListOf()
                    groups.last().first += value.lowercase()
                    collectingAgents = true
                } else {
                    collectingAgents = false
                    groups.lastOrNull()?.second?.add(name to value)
                }
            }
            val mine = groups.filter { (agents, _) -> agents.any { it != "*" && agent.lowercase().startsWith(it) } }
                .ifEmpty { groups.filter { (agents, _) -> "*" in agents } }
            val lines = mine.flatMap { it.second }
            val rules = lines.mapNotNull { (name, value) ->
                when (name) {
                    "allow" -> Rule(true, value)
                    "disallow" -> Rule(false, value)
                    else -> null
                }
            }
            val delay = lines.firstOrNull { it.first == "crawl-delay" }?.second?.toDoubleOrNull()?.toLong()
            return Robots(rules, delay)
        }
    }
}
