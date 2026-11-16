package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.CardExchangeCodesRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.CARD_EXCHANGE_CODES
import io.wid.dearby.application.card.required.ExchangeCodeRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.card.ExchangeCode
import io.wid.dearby.domain.card.ExchangeCodeId
import io.wid.dearby.domain.card.GuestSessionId
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// QR 교환의 일회용 코드(card_exchange_codes). 코드 값은 없고 해시만 있다. 쓰기(consume)는 쓸 수 있는 행만 고치는 update 하나라
// 동시에 불러도 한 번만 된다(행 잠금 뒤 조건을 다시 본다)
@Repository
class JooqExchangeCodeRepository(private val dslContext: DSLContext) : ExchangeCodeRepository {

    override fun create(exchangeCode: ExchangeCode, codeHash: String) {
        dslContext.insertInto(CARD_EXCHANGE_CODES)
            .set(CARD_EXCHANGE_CODES.ID, exchangeCode.id)
            .set(CARD_EXCHANGE_CODES.CODE_HASH, codeHash)
            .set(CARD_EXCHANGE_CODES.USER_ID, exchangeCode.userId)
            .set(CARD_EXCHANGE_CODES.CARD_ID, exchangeCode.cardId)
            .set(CARD_EXCHANGE_CODES.ACTIVITY_ID, exchangeCode.activityId)
            .set(CARD_EXCHANGE_CODES.CREATED_AT, exchangeCode.createdAt)
            .set(CARD_EXCHANGE_CODES.EXPIRES_AT, exchangeCode.expiresAt)
            .execute()
    }

    override fun revokeUnused(userId: UserId, at: OffsetDateTime): Int = dslContext.update(CARD_EXCHANGE_CODES)
        .set(CARD_EXCHANGE_CODES.REVOKED_AT, at)
        .where(
            CARD_EXCHANGE_CODES.USER_ID.eq(userId),
            CARD_EXCHANGE_CODES.USED_AT.isNull,
            CARD_EXCHANGE_CODES.REVOKED_AT.isNull,
        )
        .execute()

    override fun findLatest(userId: UserId): ExchangeCode? = dslContext.selectFrom(CARD_EXCHANGE_CODES)
        .where(CARD_EXCHANGE_CODES.USER_ID.eq(userId))
        .orderBy(CARD_EXCHANGE_CODES.CREATED_AT.desc(), CARD_EXCHANGE_CODES.ID)
        .limit(1)
        .fetchOne()
        ?.let(::toExchangeCode)

    override fun findByHash(codeHash: String): ExchangeCode? = dslContext.selectFrom(CARD_EXCHANGE_CODES)
        .where(CARD_EXCHANGE_CODES.CODE_HASH.eq(codeHash))
        .fetchOne()
        ?.let(::toExchangeCode)

    override fun consume(exchangeCodeId: ExchangeCodeId, usedBy: UserId, at: OffsetDateTime): Boolean =
        dslContext.update(CARD_EXCHANGE_CODES)
            .set(CARD_EXCHANGE_CODES.USED_AT, at)
            .set(CARD_EXCHANGE_CODES.USED_BY, usedBy)
            .where(
                CARD_EXCHANGE_CODES.ID.eq(exchangeCodeId),
                CARD_EXCHANGE_CODES.USED_AT.isNull,
                CARD_EXCHANGE_CODES.REVOKED_AT.isNull,
                CARD_EXCHANGE_CODES.EXPIRES_AT.gt(at),
            )
            .execute() == 1

    override fun consumeByGuest(exchangeCodeId: ExchangeCodeId, guestSessionId: GuestSessionId, at: OffsetDateTime) =
        dslContext.update(CARD_EXCHANGE_CODES)
            .set(CARD_EXCHANGE_CODES.USED_AT, at)
            .set(CARD_EXCHANGE_CODES.USED_BY_GUEST, guestSessionId)
            .where(
                CARD_EXCHANGE_CODES.ID.eq(exchangeCodeId),
                CARD_EXCHANGE_CODES.USED_AT.isNull,
                CARD_EXCHANGE_CODES.REVOKED_AT.isNull,
                CARD_EXCHANGE_CODES.EXPIRES_AT.gt(at),
            )
            .execute() == 1

    override fun moveGuestUse(guestSessionId: GuestSessionId, userId: UserId): Int =
        dslContext.update(CARD_EXCHANGE_CODES)
            .set(CARD_EXCHANGE_CODES.USED_BY, userId)
            .setNull(CARD_EXCHANGE_CODES.USED_BY_GUEST)
            .where(CARD_EXCHANGE_CODES.USED_BY_GUEST.eq(guestSessionId))
            .execute()

    override fun deleteExpiredBefore(before: OffsetDateTime): Int =
        dslContext.deleteFrom(CARD_EXCHANGE_CODES).where(CARD_EXCHANGE_CODES.EXPIRES_AT.lt(before)).execute()

    private fun toExchangeCode(record: CardExchangeCodesRecord) = ExchangeCode(
        id = record.id!!,
        userId = record.userId!!,
        cardId = record.cardId!!,
        activityId = record.activityId,
        createdAt = record.createdAt!!,
        expiresAt = record.expiresAt!!,
        usedAt = record.usedAt,
        usedBy = record.usedBy,
        revokedAt = record.revokedAt,
        usedByGuest = record.usedByGuest,
    )
}
