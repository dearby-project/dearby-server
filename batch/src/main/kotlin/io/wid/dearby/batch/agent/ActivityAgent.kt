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

    // 도구 없이 한 번 묻는다(방법 알아내기: 받은 페이지 글 · 수집한 값 · 정답으로 칸별 찾는 방법). 비용 상한 COLLECTION_LEARN_MAX_BUDGET_USD
    fun learn(systemPrompt: String, prompt: String): AgentReply

    // 방법 알아내기에 쓰는 모델(실행 기록용)
    val learnModel: String

    // 수집 대상 찾기 한 번: 조직 하나를 웹 검색 · fetch_page로 살펴 시리즈 후보를 submit_candidate로 낸다.
    // 한도는 찾기 설정(COLLECTION_DISCOVER_MODEL · _MAX_TURNS · _MAX_BUDGET_USD · _TIMEOUT)
    fun discover(systemPrompt: String, request: String, toolbox: DiscoveryToolbox): AgentRun

    // 찾기에 쓰는 모델(실행 기록용)
    val discoverModel: String
}

// Claude 인증이 안 됨(로그인 안 됨 · 토큰 만료 · 틀린 토큰). 스케줄러가 그 확인의 나머지 시리즈를 열지 않고, 에이전트는 한동안 준비 안 됨으로 본다
class AgentAuthException(message: String) : RuntimeException(message)

data class AgentRun(val turns: Int, val costUsd: Double?, val maxTurnsHit: Boolean, val usage: Map<String, Long>)

data class AgentReply(val text: String, val costUsd: Double?, val usage: Map<String, Long> = emptyMap())
