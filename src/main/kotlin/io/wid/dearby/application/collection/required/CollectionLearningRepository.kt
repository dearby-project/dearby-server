package io.wid.dearby.application.collection.required

import io.wid.dearby.domain.collection.CollectionHint
import io.wid.dearby.domain.collection.CollectionLearning
import io.wid.dearby.domain.program.ProgramId
import java.time.OffsetDateTime
import java.util.UUID

// 확인하며 되풀이하기의 방법 알아내기 · 운영자 힌트 저장소(V93)
interface CollectionLearningRepository {

    fun createLearning(learning: CollectionLearning)

    fun updateLearning(learning: CollectionLearning)

    fun findLearning(id: UUID): CollectionLearning?

    // 결과 하나의 아직 가져가지 않은(REQUESTED) 방법 알아내기(같은 결과의 요청은 하나로 합친다)
    fun findRequestedLearning(itemId: UUID): CollectionLearning?

    fun findLearnings(programId: ProgramId, limit: Int): List<CollectionLearning>

    fun hasOpenLearning(programId: ProgramId): Boolean

    // 가장 먼저 요청된 REQUESTED 하나를 RUNNING으로 바꿔 가져간다
    fun claimLearning(now: OffsetDateTime): CollectionLearning?

    fun failStaleLearnings(startedBefore: OffsetDateTime, now: OffsetDateTime): Int

    fun findHints(programId: ProgramId): List<CollectionHint>

    fun saveHint(hint: CollectionHint)
}
