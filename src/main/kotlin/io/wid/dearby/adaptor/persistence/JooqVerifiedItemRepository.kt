package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.VERIFIED_ITEMS
import io.wid.dearby.application.verification.required.VerifiedItemRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.verification.VerifiedItem
import io.wid.dearby.domain.verification.VerifiedSource
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 확인 기록(verified_items). (사용자, 출처, 항목 키)가 키라 다시 받은 항목은 insert … on conflict로 owned와 시각만 새로 한다
@Repository
class JooqVerifiedItemRepository(private val dslContext: DSLContext) : VerifiedItemRepository {

    // 목록 하나가 수천 개일 수 있어(Play Console 5000개까지) 여러 행을 한 문장으로 넣되 문장 하나가 너무 커지지 않게 나눈다.
    // 사용자 FK 위반은 계정이 지워진 것이다(토큰은 1분 동안 남는다)
    override fun save(
        userId: UserId,
        verifiedSource: VerifiedSource,
        verifiedItems: Collection<VerifiedItem>,
        at: OffsetDateTime,
    ) {
        try {
            verifiedItems.chunked(ROWS_PER_STATEMENT).forEach { chunk ->
                val insert = dslContext.insertInto(
                    VERIFIED_ITEMS,
                    VERIFIED_ITEMS.USER_ID,
                    VERIFIED_ITEMS.VERIFIED_SOURCE,
                    VERIFIED_ITEMS.ITEM_KEY,
                    VERIFIED_ITEMS.OWNED,
                    VERIFIED_ITEMS.VERIFIED_AT,
                )
                chunk.forEach { insert.values(userId, verifiedSource.name, it.itemKey, it.owned, at) }
                insert.onConflict(VERIFIED_ITEMS.USER_ID, VERIFIED_ITEMS.VERIFIED_SOURCE, VERIFIED_ITEMS.ITEM_KEY)
                    .doUpdate()
                    .set(VERIFIED_ITEMS.OWNED, DSL.excluded(VERIFIED_ITEMS.OWNED))
                    .set(VERIFIED_ITEMS.VERIFIED_AT, DSL.excluded(VERIFIED_ITEMS.VERIFIED_AT))
                    .execute()
            }
        } catch (e: DataIntegrityViolationException) {
            if (constraintOf(e) != USER_FOREIGN_KEY) throw e
            throw AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: $userId", e)
        }
    }

    override fun find(userId: UserId, verifiedSource: VerifiedSource, itemKey: String): VerifiedItem? =
        dslContext.select(VERIFIED_ITEMS.ITEM_KEY, VERIFIED_ITEMS.OWNED)
            .from(VERIFIED_ITEMS)
            .where(
                VERIFIED_ITEMS.USER_ID.eq(userId),
                VERIFIED_ITEMS.VERIFIED_SOURCE.eq(verifiedSource.name),
                VERIFIED_ITEMS.ITEM_KEY.eq(itemKey),
            )
            .fetchOne { VerifiedItem(it.value1()!!, it.value2()) }

    override fun destroyWithdrawnBefore(withdrawnBefore: OffsetDateTime): Int = dslContext.deleteFrom(VERIFIED_ITEMS)
        .where(
            VERIFIED_ITEMS.USER_ID.`in`(
                DSL.select(USERS.ID).from(USERS).where(USERS.DELETED_AT.lt(withdrawnBefore)),
            ),
        )
        .execute()

    // 제약 이름으로 어떤 위반인지 가린다(JooqProjectRepository와 같은 방식)
    private fun constraintOf(e: DataIntegrityViolationException): String? = generateSequence<Throwable>(e) { it.cause }
        .filterIsInstance<PSQLException>()
        .firstOrNull()
        ?.serverErrorMessage
        ?.constraint

    private companion object {
        const val USER_FOREIGN_KEY = "verified_items_user_id_fkey"
        const val ROWS_PER_STATEMENT = 1000
    }
}
