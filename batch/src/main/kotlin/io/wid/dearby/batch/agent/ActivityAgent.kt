package io.wid.dearby.batch.agent

// 수집을 맡는 쪽. 운영은 Claude CLI(ClaudeCliAgent), 로컬 확인은 고정 결과(FixtureAgent, Claude를 부르지 않는다)
interface ActivityAgent {

    // 실행 기록에 남길 모델 이름
    val model: String

    // 지금 수집할 수 없는 까닭(인증 · CLI 없음 등). 없으면 null
    fun problem(): String?

    // 수집 한 번: 공통 지침(systemPrompt)과 요청으로 Claude가 도구(toolbox)를 불러 기수를 제출한다
    fun collect(systemPrompt: String, request: String, toolbox: AgentToolbox): AgentRun

    // 도구 없이 한 번 묻는다(지침 수정안). 답 글을 돌려준다
    fun revise(systemPrompt: String, prompt: String): AgentReply
}

data class AgentRun(val turns: Int, val costUsd: Double?, val maxTurnsHit: Boolean, val usage: Map<String, Long>)

data class AgentReply(val text: String, val costUsd: Double?)
