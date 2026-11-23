package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.CollectorTokensRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.COLLECTOR_TOKENS
import io.wid.dearby.application.collection.required.CollectorTokenRepository
import io.wid.dearby.domain.collection.CollectorToken
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

// 수집 배치의 서비스 토큰(collector_tokens, V84). 값은 없고 해시만 있다
@Repository
class JooqCollectorTokenRepository(private val dslContext: DSLContext) : CollectorTokenRepository {

    override fun create(token: CollectorToken) {
        dslContext.insertInto(T)
            .set(T.ID, token.id)
            .set(T.NAME, token.name)
            .set(T.TOKEN_HASH, token.tokenHash)
            .set(T.TOKEN_HINT, token.tokenHint)
            .set(T.CREATED_BY, token.createdBy)
            .set(T.CREATED_AT, token.createdAt)
            .execute()
    }

    override fun findAll(): List<CollectorToken> =
        dslContext.selectFrom(T).orderBy(T.CREATED_AT.desc()).fetch { it.toToken() }

    override fun findActiveByHash(tokenHash: String): CollectorToken? =
        dslContext.selectFrom(T).where(T.TOKEN_HASH.eq(tokenHash), T.REVOKED_AT.isNull).fetchOne()?.toToken()

    override fun revoke(id: UUID, at: OffsetDateTime): Boolean =
        dslContext.update(T).set(T.REVOKED_AT, at).where(T.ID.eq(id), T.REVOKED_AT.isNull).execute() == 1

    override fun touch(id: UUID, at: OffsetDateTime) {
        dslContext.update(T).set(T.LAST_USED_AT, at).where(T.ID.eq(id)).execute()
    }

    private fun CollectorTokensRecord.toToken() =
        CollectorToken(id!!, name!!, tokenHash!!, tokenHint!!, createdBy, createdAt!!, lastUsedAt, revokedAt)

    private companion object {
        val T = COLLECTOR_TOKENS
    }
}
