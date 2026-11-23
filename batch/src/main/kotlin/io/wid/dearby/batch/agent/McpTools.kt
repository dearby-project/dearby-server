package io.wid.dearby.batch.agent

import tools.jackson.databind.JsonNode

// MCP 도구 서버(McpToolServer)가 내보이는 도구 묶음. 수집은 AgentToolbox(fetch_page · submit_activity · finish),
// 수집 대상 찾기는 DiscoveryToolbox(fetch_page · submit_candidate · finish)
interface McpTools {

    // MCP tools/list 모양(name · description · inputSchema)
    val definitions: List<Map<String, Any>>

    fun call(name: String, arguments: JsonNode): AgentToolbox.Result

    // Claude CLI --allowedTools에 넣을 이름(mcp__<서버>__<도구>)
    val allowedToolNames: List<String>
        get() = definitions.map { "mcp__${AgentToolbox.SERVER}__${it["name"]}" }
}
