package io.wid.dearby.batch.collect

import io.wid.dearby.batch.CollectorProperties
import io.wid.dearby.batch.agent.ActivityAgent
import io.wid.dearby.batch.agent.AgentAuthException
import io.wid.dearby.batch.api.CollectorApi
import io.wid.dearby.batch.discover.DiscoveryRunner
import io.wid.dearby.batch.fetch.BrowserRenderer
import io.wid.dearby.batch.learn.LearningRunner
import io.wid.dearby.batch.optimize.OptimizationRunner
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

// 짧은 확인(기본 15초, 앞 확인이 끝난 뒤부터 잰다)마다 운영자가 기다리는 일(방법 알아내기 · 운영자가 누른 다시 수집)을 하고,
// 정기 확인 주기(기본 5분)가 지났으면 오늘 돌 정기 수집과 기다리는 최적화 하나도 한다. 수집 대상 찾기는 짧은 확인마다 운영자가 누른
// "다시 찾기" 하나를, 정기 확인마다(COLLECTION_DISCOVER_ENABLED일 때) 자동 찾기 차례의 조직 COLLECTION_DISCOVER_PER_POLL개를 한다. 방법 알아내기를 먼저 해서
// "정답 → 방법 알아내기 → 새 판 → 다시 수집"이 한 확인 안에서 이어진다(서버는 방법 알아내기가 끝날 때까지 그 시리즈의 다시 수집을 내주지 않는다).
// 켜는 값 · 서비스 토큰 · 에이전트(Claude 인증)가 갖춰지지 않으면 아무것도 부르지 않고 그 까닭만 (바뀔 때 한 번) 남긴다.
// 한 시리즈가 실패해도 다음 시리즈는 계속한다. "같은 시리즈는 하루에 한 번"은 서버가 지킨다
@Component
class CollectionScheduler(
    private val properties: CollectorProperties,
    private val api: CollectorApi,
    private val agent: ActivityAgent,
    private val runner: CollectionRunner,
    private val optimizer: OptimizationRunner,
    private val learner: LearningRunner,
    private val discoverer: DiscoveryRunner,
    private val renderer: BrowserRenderer,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile private var lastProblem: String? = "시작"

    // 마지막 정기 확인 시각(0이면 아직 안 함: 뜬 뒤 첫 확인은 정기 확인이다)
    @Volatile private var lastFull = 0L

    // 뜨자마자 지금 상태(준비됨 · 대기 까닭)를 한 번 남긴다(배포 스크립트가 이 줄을 보여 준다)
    @EventListener(ApplicationReadyEvent::class)
    fun ready() {
        report(problem())
        log.info("브라우저 렌더링: {}", renderer.problem() ?: "켜짐(${properties.browserPath})")
    }

    @Scheduled(
        fixedDelayString = "\${dearby.collection.active-poll-interval}",
        initialDelayString = "\${dearby.collection.initial-delay}",
    )
    fun tick() {
        val problem = problem()
        report(problem)
        if (problem != null) return
        val now = System.currentTimeMillis()
        val full = now - lastFull >= properties.pollInterval.toMillis()
        try {
            if (properties.learnEnabled) learnAll()
            collectDue(manualOnly = !full)
            discover(auto = false, limit = 1)
            if (full) {
                lastFull = now
                if (properties.discoverEnabled) discover(auto = true, limit = properties.discoverPerPoll)
                if (properties.optimizeEnabled) optimizeOne()
            }
        } catch (e: AgentAuthException) {
            log.warn("{}. 이번 확인의 남은 시리즈 · 찾기 · 최적화는 건너뜀", e.message)
        } catch (e: CollectorApi.ApiException) {
            log.warn("API 서버 오류: {}", e.message)
        } catch (e: java.io.IOException) {
            log.warn("API 서버에 닿지 않음: {}", e.message)
        }
    }

    private fun report(problem: String?) {
        if (problem == lastProblem) return
        if (problem == null) log.info("수집 배치 준비됨(에이전트 {})", agent.model) else log.info("수집 대기: {}", problem)
        lastProblem = problem
    }

    private fun problem(): String? = when {
        !properties.enabled -> "꺼져 있음(COLLECTION_ENABLED)"
        properties.token.isNullOrBlank() -> "서비스 토큰이 없음(COLLECTOR_TOKEN)"
        else -> agent.problem()
    }

    // 한 시리즈의 어떤 실패도 다음 시리즈를 막지 않는다(실행을 연 뒤의 실패는 CollectionRunner가 실행 기록에 남긴다)
    @Suppress("TooGenericExceptionCaught")
    private fun collectDue(manualOnly: Boolean) {
        api.due(manualOnly).forEach { due ->
            try {
                runner.collect(due)
            } catch (e: AgentAuthException) {
                throw e
            } catch (e: CollectorApi.ApiException) {
                if (e.status == UNAUTHORIZED) throw e
                log.warn("{}: 수집하지 못함: {}", due.name, e.message)
            } catch (e: java.io.IOException) {
                log.warn("{}: 수집하지 못함: {}", due.name, e.message)
            } catch (e: RuntimeException) {
                log.warn("{}: 수집하지 못함", due.name, e)
            }
        }
    }

    // 기다리는 방법 알아내기를 차례로(한 확인에 LEARN_PER_TICK개까지). 하나는 Claude 한 번(가볍게)이다
    private fun learnAll() {
        repeat(LEARN_PER_TICK) {
            val task = api.claimLearning() ?: return
            learner.run(task)
        }
    }

    // 찾을 조직을 limit개까지 차례로(운영자 요청이 먼저, auto면 자동 찾기 차례의 조직도). 조직 하나는 Claude 실행 한 번이다
    private fun discover(auto: Boolean, limit: Int) {
        repeat(limit) {
            val task = api.claimDiscovery(auto) ?: return
            discoverer.run(task)
        }
    }

    private fun optimizeOne() {
        val dataset = api.claimOptimization() ?: return
        optimizer.run(dataset)
    }

    private companion object {
        const val UNAUTHORIZED = 401
        const val LEARN_PER_TICK = 5
    }
}
