package io.wid.dearby.batch.collect

import io.wid.dearby.batch.CollectorProperties
import io.wid.dearby.batch.agent.ActivityAgent
import io.wid.dearby.batch.agent.AgentAuthException
import io.wid.dearby.batch.api.CollectorApi
import io.wid.dearby.batch.fetch.BrowserRenderer
import io.wid.dearby.batch.optimize.OptimizationRunner
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

// 정기 확인(기본 5분, 앞 확인이 끝난 뒤부터 잰다). 오늘 돌 시리즈를 차례로 수집하고, 기다리는 최적화를 하나 가져가 돌린다.
// 켜는 값 · 서비스 토큰 · 에이전트(Claude 인증)가 갖춰지지 않으면 아무것도 부르지 않고 그 까닭만 (바뀔 때 한 번) 남긴다.
// 한 시리즈가 실패해도 다음 시리즈는 계속한다. "같은 시리즈는 하루에 한 번"은 서버가 지킨다
@Component
class CollectionScheduler(
    private val properties: CollectorProperties,
    private val api: CollectorApi,
    private val agent: ActivityAgent,
    private val runner: CollectionRunner,
    private val optimizer: OptimizationRunner,
    private val renderer: BrowserRenderer,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile private var lastProblem: String? = "시작"

    // 뜨자마자 지금 상태(준비됨 · 대기 까닭)를 한 번 남긴다(배포 스크립트가 이 줄을 보여 준다)
    @EventListener(ApplicationReadyEvent::class)
    fun ready() {
        report(problem())
        log.info("브라우저 렌더링: {}", renderer.problem() ?: "켜짐(${properties.browserPath})")
    }

    @Scheduled(
        fixedDelayString = "\${dearby.collection.poll-interval}",
        initialDelayString = "\${dearby.collection.initial-delay}",
    )
    fun tick() {
        val problem = problem()
        report(problem)
        if (problem != null) return
        try {
            collectDue()
            if (properties.optimizeEnabled) optimizeOne()
        } catch (e: AgentAuthException) {
            log.warn("{}. 이번 확인의 남은 시리즈 · 최적화는 건너뜀", e.message)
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
    private fun collectDue() {
        api.due().forEach { due ->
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

    private fun optimizeOne() {
        val dataset = api.claimOptimization() ?: return
        optimizer.run(dataset)
    }

    private companion object {
        const val UNAUTHORIZED = 401
    }
}
