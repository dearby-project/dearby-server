package io.wid.dearby.adaptor.scheduling

import io.wid.dearby.application.collection.CollectionImportApplier
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

// 가져온 수집 결과 반영(CollectionImportApplier, docs/api/collection.md "가져온 수집 결과 반영")을 서버가 다 뜬 뒤 한 번 돌린다.
// 반영할 실행이 없으면(개발 · 테스트 · CI DB는 늘 그렇다) 조회 한 번으로 조용히 끝난다. 무엇이 실패해도 기동은 막지 않는다(로그만 남긴다).
// 운영은 한 대라 서버 사이 잠금은 두지 않는다(같은 결과를 두 번 반영하지 않게 결과마다 잠그고 상태를 다시 본다)
@Component
class CollectionImportRunner(private val importApplier: CollectionImportApplier) {

    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener(ApplicationReadyEvent::class)
    fun run() {
        runCatching { importApplier.applyAll() }
            .onSuccess { if (it.runs > 0) log.info("Imported collection runs applied: {}", it) }
            .onFailure { log.error("Imported collection runs not applied", it) }
    }
}
