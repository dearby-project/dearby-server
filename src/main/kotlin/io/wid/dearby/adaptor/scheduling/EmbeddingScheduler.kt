package io.wid.dearby.adaptor.scheduling

import io.wid.dearby.application.recommendation.EmbeddingIndexService
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

// 맞춤 대기열의 색인(EmbeddingIndexService.refresh, docs/api/recommendation.md "임베딩 만들기")을 서버가 뜬 뒤 dearby.embedding.initial-delay에
// 한 번(비어 있는 것을 모두 채운다), 그 뒤 끝날 때마다 dearby.embedding.refresh-interval 뒤에 다시 돌린다. 새로 만들거나 고친 활동은 다음 실행에서 임베딩된다.
// 잠금은 두지 않는다: 같은 글은 같은 해시라 두 서버가 함께 돌아도 결과가 같다(스케줄링은 RetentionScheduler가 켠다)
@Component
class EmbeddingScheduler(private val embeddingIndexService: EmbeddingIndexService) {

    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(
        initialDelayString = "\${dearby.embedding.initial-delay}",
        fixedDelayString = "\${dearby.embedding.refresh-interval}",
    )
    fun run() {
        runCatching { embeddingIndexService.refresh() }.onFailure { log.error("Embedding refresh failed", it) }
    }
}
