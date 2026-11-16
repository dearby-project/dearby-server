package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.CardGrantsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.CARD_GRANTS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.card.required.CardGrantRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.card.CardGrant
import io.wid.dearby.domain.card.CardGrantId
import io.wid.dearby.domain.card.CardId
import io.wid.dearby.domain.card.GrantSource
import io.wid.dearby.domain.card.GuestSessionId
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

// 건넨 기록(card_grants). 목록은 상대(받은 목록이면 건넨 사람, 건넨 목록이면 받은 사람)의 프로필이 보이는 것만 준다: 내용을 파기하지
// 않았고 주인이 탈퇴하지 않았다(JooqProfileRepository의 LIVE와 같은 조건, 탈퇴는 users를 읽기만 한다)
@Repository
@Suppress("TooManyFunctions") // 포트(CardGrantRepository)의 쿼리마다 함수 하나다
class JooqCardGrantRepository(private val dslContext: DSLContext) : CardGrantRepository {

    override fun find(cardGrantId: CardGrantId): CardGrant? =
        dslContext.selectFrom(CARD_GRANTS).where(CARD_GRANTS.ID.eq(cardGrantId)).fetchOne()?.let(::toCardGrant)

    override fun findForUpdate(cardGrantId: CardGrantId): CardGrant? = dslContext.selectFrom(
        CARD_GRANTS,
    ).where(CARD_GRANTS.ID.eq(cardGrantId)).forUpdate().fetchOne()?.let(::toCardGrant)

    override fun findByPair(giverId: UserId, receiverId: UserId): CardGrant? =
        dslContext.selectFrom(CARD_GRANTS).where(pair(giverId, receiverId)).fetchOne()?.let(::toCardGrant)

    override fun findByPairForUpdate(giverId: UserId, receiverId: UserId): CardGrant? =
        dslContext.selectFrom(CARD_GRANTS).where(pair(giverId, receiverId)).forUpdate().fetchOne()?.let(::toCardGrant)

    override fun findAllReceived(receiverId: UserId, metActivityId: ActivityId?): List<CardGrant> =
        dslContext.selectFrom(CARD_GRANTS)
            .where(
                CARD_GRANTS.RECEIVER_ID.eq(receiverId),
                live(CARD_GRANTS.GIVER_ID),
                metActivityId?.let(CARD_GRANTS.MET_ACTIVITY_ID::eq) ?: DSL.noCondition(),
            )
            .orderBy(CARD_GRANTS.MET_AT.desc(), CARD_GRANTS.ID)
            .fetch(::toCardGrant)

    override fun findByGuest(giverId: UserId, guestSessionId: GuestSessionId): CardGrant? =
        dslContext.selectFrom(CARD_GRANTS).where(guest(giverId, guestSessionId)).fetchOne()?.let(::toCardGrant)

    override fun findByGuestForUpdate(giverId: UserId, guestSessionId: GuestSessionId): CardGrant? =
        dslContext.selectFrom(CARD_GRANTS).where(guest(giverId, guestSessionId)).forUpdate().fetchOne()
            ?.let(::toCardGrant)

    override fun findAllReceivedByGuest(guestSessionId: GuestSessionId): List<CardGrant> =
        dslContext.selectFrom(CARD_GRANTS)
            .where(CARD_GRANTS.GUEST_SESSION_ID.eq(guestSessionId), live(CARD_GRANTS.GIVER_ID))
            .orderBy(CARD_GRANTS.MET_AT.desc(), CARD_GRANTS.ID)
            .fetch(::toCardGrant)

    override fun findAllByGuestForUpdate(guestSessionId: GuestSessionId): List<CardGrant> =
        dslContext.selectFrom(CARD_GRANTS)
            .where(CARD_GRANTS.GUEST_SESSION_ID.eq(guestSessionId))
            .orderBy(CARD_GRANTS.ID)
            .forUpdate()
            .fetch(::toCardGrant)

    // 게스트에게 건넨 기록은 받은 사람의 프로필이 없으므로 늘 든다
    override fun findAllGiven(giverId: UserId): List<CardGrant> = dslContext.selectFrom(CARD_GRANTS)
        .where(CARD_GRANTS.GIVER_ID.eq(giverId), CARD_GRANTS.RECEIVER_ID.isNull.or(live(CARD_GRANTS.RECEIVER_ID)))
        .orderBy(CARD_GRANTS.GIVEN_AT.desc(), CARD_GRANTS.ID)
        .fetch(::toCardGrant)

    override fun create(cardGrant: CardGrant, at: OffsetDateTime) {
        dslContext.insertInto(CARD_GRANTS)
            .set(CARD_GRANTS.ID, cardGrant.id)
            .set(CARD_GRANTS.GIVER_ID, cardGrant.giverId)
            .set(values(cardGrant))
            .set(CARD_GRANTS.CREATED_AT, at)
            .set(CARD_GRANTS.UPDATED_AT, at)
            .execute()
    }

    override fun update(cardGrant: CardGrant, at: OffsetDateTime) {
        dslContext.update(CARD_GRANTS)
            .set(values(cardGrant))
            .set(CARD_GRANTS.UPDATED_AT, at)
            .where(CARD_GRANTS.ID.eq(cardGrant.id))
            .execute()
    }

    override fun delete(cardGrantId: CardGrantId) {
        dslContext.deleteFrom(CARD_GRANTS).where(CARD_GRANTS.ID.eq(cardGrantId)).execute()
    }

    override fun countByCard(cardId: CardId): Int = dslContext.fetchCount(CARD_GRANTS, CARD_GRANTS.CARD_ID.eq(cardId))

    override fun moveCard(from: CardId, to: CardId?, at: OffsetDateTime): Int = dslContext.update(CARD_GRANTS)
        .set(CARD_GRANTS.CARD_ID, to)
        .set(CARD_GRANTS.UPDATED_AT, at)
        .where(CARD_GRANTS.CARD_ID.eq(from))
        .execute()

    override fun findLastGivenCardId(giverId: UserId, activityId: ActivityId?): CardId? =
        dslContext.select(CARD_GRANTS.CARD_ID).from(CARD_GRANTS)
            .where(
                CARD_GRANTS.GIVER_ID.eq(giverId),
                CARD_GRANTS.CARD_ID.isNotNull,
                activityId?.let(CARD_GRANTS.ACTIVITY_ID::eq) ?: DSL.noCondition(),
            )
            .orderBy(CARD_GRANTS.GIVEN_AT.desc(), CARD_GRANTS.ID)
            .limit(1)
            .fetchOne()
            ?.value1()

    override fun destroyWithdrawnBefore(before: OffsetDateTime): Int {
        val withdrawn = DSL.select(USERS.ID).from(USERS).where(USERS.DELETED_AT.lt(before))
        return dslContext.deleteFrom(CARD_GRANTS)
            .where(CARD_GRANTS.GIVER_ID.`in`(withdrawn).or(CARD_GRANTS.RECEIVER_ID.`in`(withdrawn)))
            .execute()
    }

    private fun guest(giverId: UserId, guestSessionId: GuestSessionId) =
        CARD_GRANTS.GIVER_ID.eq(giverId).and(CARD_GRANTS.GUEST_SESSION_ID.eq(guestSessionId))

    private fun pair(giverId: UserId, receiverId: UserId) =
        CARD_GRANTS.GIVER_ID.eq(giverId).and(CARD_GRANTS.RECEIVER_ID.eq(receiverId))

    // 그 사용자의 프로필이 보인다(파기하지 않았고 탈퇴하지 않았다)
    private fun live(userId: Field<UUID?>): Condition = DSL.exists(
        DSL.selectOne().from(PROFILES).where(PROFILES.USER_ID.eq(userId), PROFILES.DELETED_AT.isNull),
    ).and(DSL.notExists(DSL.selectOne().from(USERS).where(USERS.ID.eq(userId), USERS.DELETED_AT.isNotNull)))

    // 만들기 · 고치기가 함께 쓰는 값(id · 건넨 사람 · 시각 밖의 칸). 받은 쪽은 이관할 때 게스트 세션에서 회원으로 바뀐다
    private fun values(cardGrant: CardGrant): Map<Field<*>, Any?> = mapOf(
        CARD_GRANTS.RECEIVER_ID to cardGrant.receiverId,
        CARD_GRANTS.GUEST_SESSION_ID to cardGrant.guestSessionId,
        CARD_GRANTS.CARD_ID to cardGrant.cardId,
        CARD_GRANTS.SOURCE to cardGrant.source.name,
        CARD_GRANTS.ACTIVITY_ID to cardGrant.activityId,
        CARD_GRANTS.MET_ACTIVITY_ID to cardGrant.metActivityId,
        CARD_GRANTS.MET_AT to cardGrant.metAt,
        CARD_GRANTS.MEMO to cardGrant.memo,
        CARD_GRANTS.GIVEN_AT to cardGrant.givenAt,
    )

    private fun toCardGrant(record: CardGrantsRecord) = CardGrant(
        id = record.id!!,
        giverId = record.giverId!!,
        receiverId = record.receiverId,
        cardId = record.cardId,
        source = GrantSource.valueOf(record.source!!),
        activityId = record.activityId,
        metActivityId = record.metActivityId,
        metAt = record.metAt!!,
        memo = record.memo,
        givenAt = record.givenAt!!,
        guestSessionId = record.guestSessionId,
    )
}
