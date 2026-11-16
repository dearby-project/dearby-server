package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.GUEST_CLAIM_CODES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.GUEST_SESSIONS
import io.wid.dearby.application.card.required.GuestSessionRepository
import io.wid.dearby.domain.card.GuestClaimCode
import io.wid.dearby.domain.card.GuestClaimCodeId
import io.wid.dearby.domain.card.GuestSession
import io.wid.dearby.domain.card.GuestSessionId
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 게스트 세션과 이관 코드(guest_sessions · guest_claim_codes, V56). 값은 저장하지 않고 해시로만 넣고 찾는다
@Repository
@Suppress("TooManyFunctions") // 포트(GuestSessionRepository)의 쿼리마다 함수 하나다
class JooqGuestSessionRepository(private val dslContext: DSLContext) : GuestSessionRepository {

    override fun create(guestSession: GuestSession, tokenHash: String) {
        dslContext.insertInto(GUEST_SESSIONS)
            .set(GUEST_SESSIONS.ID, guestSession.id)
            .set(GUEST_SESSIONS.TOKEN_HASH, tokenHash)
            .set(GUEST_SESSIONS.CREATED_AT, guestSession.createdAt)
            .set(GUEST_SESSIONS.EXPIRES_AT, guestSession.expiresAt)
            .execute()
    }

    override fun findByHash(tokenHash: String, at: OffsetDateTime): GuestSession? =
        dslContext.selectFrom(GUEST_SESSIONS)
            .where(GUEST_SESSIONS.TOKEN_HASH.eq(tokenHash), GUEST_SESSIONS.EXPIRES_AT.gt(at))
            .fetchOne { GuestSession(it.id!!, it.createdAt!!, it.expiresAt!!) }

    override fun lock(guestSessionId: GuestSessionId, at: OffsetDateTime): Boolean =
        dslContext.select(GUEST_SESSIONS.ID).from(GUEST_SESSIONS)
            .where(GUEST_SESSIONS.ID.eq(guestSessionId), GUEST_SESSIONS.EXPIRES_AT.gt(at))
            .forUpdate()
            .fetchOne() != null

    override fun extend(guestSessionId: GuestSessionId, expiresAt: OffsetDateTime) {
        dslContext.update(GUEST_SESSIONS)
            .set(GUEST_SESSIONS.EXPIRES_AT, expiresAt)
            .where(GUEST_SESSIONS.ID.eq(guestSessionId))
            .execute()
    }

    override fun delete(guestSessionId: GuestSessionId) {
        dslContext.deleteFrom(GUEST_SESSIONS).where(GUEST_SESSIONS.ID.eq(guestSessionId)).execute()
    }

    override fun deleteExpiredBefore(before: OffsetDateTime): Int =
        dslContext.deleteFrom(GUEST_SESSIONS).where(GUEST_SESSIONS.EXPIRES_AT.lt(before)).execute()

    override fun createClaimCode(guestClaimCode: GuestClaimCode, codeHash: String) {
        dslContext.insertInto(GUEST_CLAIM_CODES)
            .set(GUEST_CLAIM_CODES.ID, guestClaimCode.id)
            .set(GUEST_CLAIM_CODES.CODE_HASH, codeHash)
            .set(GUEST_CLAIM_CODES.GUEST_SESSION_ID, guestClaimCode.guestSessionId)
            .set(GUEST_CLAIM_CODES.CREATED_AT, guestClaimCode.createdAt)
            .set(GUEST_CLAIM_CODES.EXPIRES_AT, guestClaimCode.expiresAt)
            .execute()
    }

    override fun revokeClaimCodes(guestSessionId: GuestSessionId, at: OffsetDateTime): Int =
        dslContext.update(GUEST_CLAIM_CODES)
            .set(GUEST_CLAIM_CODES.REVOKED_AT, at)
            .where(
                GUEST_CLAIM_CODES.GUEST_SESSION_ID.eq(guestSessionId),
                GUEST_CLAIM_CODES.USED_AT.isNull,
                GUEST_CLAIM_CODES.REVOKED_AT.isNull,
            )
            .execute()

    override fun findClaimCodeByHash(codeHash: String): GuestClaimCode? =
        dslContext.selectFrom(GUEST_CLAIM_CODES).where(GUEST_CLAIM_CODES.CODE_HASH.eq(codeHash)).fetchOne {
            GuestClaimCode(
                id = it.id!!,
                guestSessionId = it.guestSessionId!!,
                createdAt = it.createdAt!!,
                expiresAt = it.expiresAt!!,
                usedAt = it.usedAt,
                revokedAt = it.revokedAt,
            )
        }

    override fun consumeClaimCode(guestClaimCodeId: GuestClaimCodeId, at: OffsetDateTime): Boolean =
        dslContext.update(GUEST_CLAIM_CODES)
            .set(GUEST_CLAIM_CODES.USED_AT, at)
            .where(
                GUEST_CLAIM_CODES.ID.eq(guestClaimCodeId),
                GUEST_CLAIM_CODES.USED_AT.isNull,
                GUEST_CLAIM_CODES.REVOKED_AT.isNull,
                GUEST_CLAIM_CODES.EXPIRES_AT.gt(at),
            )
            .execute() == 1

    override fun deleteClaimCodesExpiredBefore(before: OffsetDateTime): Int =
        dslContext.deleteFrom(GUEST_CLAIM_CODES).where(GUEST_CLAIM_CODES.EXPIRES_AT.lt(before)).execute()
}
