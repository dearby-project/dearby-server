package io.wid.dearby.application.collection.required

import io.wid.dearby.domain.collection.CollectorToken
import java.time.OffsetDateTime
import java.util.UUID

// 수집 배치의 서비스 토큰(collector_tokens). 값은 저장하지 않고 해시만 둔다
interface CollectorTokenRepository {

    fun create(token: CollectorToken)

    fun findAll(): List<CollectorToken>

    // 거두지 않은 토큰만
    fun findActiveByHash(tokenHash: String): CollectorToken?

    fun revoke(id: UUID, at: OffsetDateTime): Boolean

    fun touch(id: UUID, at: OffsetDateTime)
}
