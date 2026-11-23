package io.wid.dearby.application.collection

import io.wid.dearby.application.collection.required.CollectionRepository
import io.wid.dearby.domain.collection.ItemStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

// 가져온 수집 결과 반영(docs/api/collection.md "가져온 수집 결과 반영"). 운영 서버 밖에서 돌려 데이터 마이그레이션으로 넣은 실행(collection_import_runs, V95)의
// 확인 대기(PENDING) 결과를 만든 차례로 하나씩 공개하기와 같은 경로(CollectionApplier.apply, 배치 행위자)로 반영한다. 서버가 뜬 뒤 한 번 부른다
// (CollectionImportRunner). 결과 하나가 실패하면 확인 없이 공개처럼 확인 대기로 두고 이유를 적은 뒤 다음으로 간다(운영자가 어드민에서 고쳐 공개한다).
// 실행을 다 돌면 실패가 있어도 반영함으로 적어 다시 뜰 때 되풀이하지 않는다
@Component
class CollectionImportApplier(
    private val repository: CollectionRepository,
    private val applier: CollectionApplier,
    private val transactions: TransactionTemplate,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    data class Result(val runs: Int, val applied: Int, val failed: Int)

    fun applyAll(): Result {
        val runIds = repository.findUnappliedImportRuns()
        var applied = 0
        var failed = 0
        runIds.forEach { runId ->
            val (runApplied, runFailed) = applyRun(runId)
            applied += runApplied
            failed += runFailed
            repository.markImportRunApplied(runId, CollectionActors.now())
            log.info("Imported collection run {} applied: {} applied, {} failed", runId, runApplied, runFailed)
        }
        return Result(runIds.size, applied, failed)
    }

    private fun applyRun(runId: UUID): Pair<Int, Int> {
        var applied = 0
        var failed = 0
        repository.findItemsByRun(runId).filter { it.status == ItemStatus.PENDING }.forEach { pending ->
            when (applyItem(pending.id)) {
                true -> applied++
                false -> failed++
                null -> Unit
            }
        }
        return applied to failed
    }

    // 결과를 잠그고 아직 확인 대기인지 다시 본 뒤 같은 트랜잭션에서 반영한다(반영이 실패하면 활동 쓰기도 함께 되돌아간다).
    // 반영했으면 true, 실패했으면 false, 그새 다른 경로로 처리된 결과라 건너뛰었으면 null
    @Suppress("TooGenericExceptionCaught") // 반영이 왜 실패하든 결과는 확인 대기로 남기고 다음 결과로 간다
    private fun applyItem(itemId: UUID): Boolean? = try {
        transactions.execute {
            repository.findItemForUpdate(itemId)
                ?.takeIf { it.status == ItemStatus.PENDING }
                ?.let { applier.apply(it, CollectionActors.COLLECTOR, null) } != null
        }.takeIf { it == true }
    } catch (e: RuntimeException) {
        log.info("Imported collection item {} not applied: {}", itemId, e.message)
        recordFailure(itemId, applier.reason(e))
        false
    }

    private fun recordFailure(itemId: UUID, reason: String) {
        transactions.executeWithoutResult {
            repository.findItemForUpdate(itemId)
                ?.takeIf { it.status == ItemStatus.PENDING }
                ?.let { repository.updateItem(it.copy(error = reason)) }
        }
    }
}
