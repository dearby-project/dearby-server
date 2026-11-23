package io.wid.dearby.batch

import org.springframework.boot.context.properties.ConfigurationProperties
import java.math.BigDecimal
import java.time.Duration

@Suppress("MagicNumber") // 기본값
// 수집 배치 설정. 값은 모두 환경 변수로 받는다(application.yaml이 이름을 잇는다, docs/api/collection.md "배치")
@ConfigurationProperties("dearby.collection")
data class CollectorProperties(
    // 꺼져 있으면(기본) 아무것도 부르지 않는다. COLLECTION_ENABLED
    val enabled: Boolean = false,
    // API 서버 주소. 운영 compose에서는 같은 네트워크의 app. COLLECTOR_API_URL
    val apiUrl: String = "http://localhost:8080",
    // 어드민에서 발급한 서비스 토큰(dct_…). COLLECTOR_TOKEN
    val token: String? = null,
    // claude(실제 수집) 또는 fixture(로컬 확인용 고정 결과, Claude를 부르지 않는다). COLLECTION_AGENT
    val agent: AgentKind = AgentKind.CLAUDE,
    // fixture 에이전트의 고정 결과 파일. COLLECTION_FIXTURE_PATH
    val fixturePath: String? = null,
    // 수집 모델. COLLECTION_MODEL
    val model: String = "claude-haiku-5-5",
    // 지침 수정안을 쓰는 모델(최적화마다 한 번). COLLECTION_OPTIMIZER_MODEL
    val optimizerModel: String = "claude-sonnet-5-5",
    val cliPath: String = "claude",
    // 시리즈 하나의 수집(Claude 실행 한 번) 전체 시간 한도
    val cliTimeout: Duration = Duration.ofMinutes(15),
    val maxTurns: Int = 15,
    // 시리즈 하나에서 fetch_page로 받을 수 있는 페이지 수(도구 서버가 지킨다)
    val maxPages: Int = 15,
    // Claude CLI --max-budget-usd(실행 한 번의 비용 환산 상한)
    val maxBudgetUsd: BigDecimal = BigDecimal("1.00"),
    // context로 받을 지난 피드백 수와 프롬프트에 넣는 분량 상한
    val feedbackLimit: Int = 10,
    val feedbackMaxChars: Int = 6000,
    // 최적화(라벨 출처 다시 수집 → 일치율 → 수정안 → 다시 재기). 한 번에 잴 라벨 수 상한(라벨마다 Claude 실행이 두 번)
    val optimizeEnabled: Boolean = true,
    val optimizeMaxLabels: Int = 12,
    // 방법 알아내기(docs/api/collection.md "방법 알아내기"): 운영자가 정답을 남기면 그 실행의 페이지를 다시 받아 Claude가 칸별 찾는 방법을 쓴다.
    // 모델은 optimizerModel을 쓴다. 다시 받을 페이지 수 · Claude에게 넘길 페이지 글 합계 · 한 번의 비용 환산 상한
    val learnEnabled: Boolean = true,
    val learnMaxPages: Int = 4,
    val learnMaxChars: Int = 30_000,
    val learnMaxBudgetUsd: BigDecimal = BigDecimal("0.30"),
    // 브라우저 렌더링(docs/api/collection.md "브라우저 렌더링"): 본문이 거의 빈 페이지를 헤드리스 Chromium으로 그린다. 기본은 꺼짐.
    // 이미지에는 빌드 인자 INSTALL_BROWSER=true일 때만 브라우저가 들어간다. COLLECTION_RENDER_ENABLED · COLLECTION_BROWSER_PATH
    val renderEnabled: Boolean = false,
    val browserPath: String = "chrome-headless-shell",
    // 수집 대상 찾기(docs/api/collection.md "수집 대상 찾기"). discoverEnabled는 자동 찾기(아직 안 찾은 조직을 차례로)만 켠다:
    // 꺼져 있어도 운영자가 "다시 찾기"를 누른 조직은 찾는다(enabled가 켜져 있을 때). 정기 확인마다 discoverPerPoll개 조직까지.
    // 모델이 비면 수집 모델(model). 조직 하나의 한도: 차례 · 페이지 · 검색(프롬프트로 알림, 실제 수는 stats) · 비용 환산 · 시간.
    // 2026-11-24 키워드가 9개 → 14개, 정부기관은 추가 검색 · 주최 확인 페이지가 늘어 차례 25 → 32, 페이지 12 → 15, 검색 12 → 16으로 올렸다
    // (실제 찾기 72곳: 차례 평균 약 17 · 많게는 31, 비용 평균 약 0.09 · 많게는 0.17달러라 비용 한도는 그대로)
    val discoverEnabled: Boolean = false,
    val discoverPerPoll: Int = 1,
    val discoverModel: String = "",
    val discoverMaxTurns: Int = 32,
    val discoverMaxPages: Int = 15,
    val discoverMaxSearches: Int = 16,
    val discoverMaxBudgetUsd: BigDecimal = BigDecimal("0.50"),
    val discoverTimeout: Duration = Duration.ofMinutes(10),
    // 정기 확인 주기(오늘 돌 정기 수집 · 최적화). COLLECTION_POLL_INTERVAL
    val pollInterval: Duration = Duration.ofMinutes(5),
    // 짧은 확인 주기(운영자가 누른 다시 수집 · 방법 알아내기만). COLLECTION_ACTIVE_POLL_INTERVAL
    val activePollInterval: Duration = Duration.ofSeconds(15),
) {
    enum class AgentKind { CLAUDE, FIXTURE }
}
