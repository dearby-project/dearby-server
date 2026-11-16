package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ProfileCardsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILE_CARDS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILE_CARD_ITEMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.card.required.CardRepository
import io.wid.dearby.application.profile.required.ProfileItemReferences
import io.wid.dearby.application.user.required.UnlinkedIdentityReferences
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.card.Card
import io.wid.dearby.domain.card.CardId
import io.wid.dearby.domain.card.CardItem
import io.wid.dearby.domain.card.CardItemKind
import io.wid.dearby.domain.profile.ContactType
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.user.IdentityProvider
import org.jooq.DSLContext
import org.jooq.Result
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 명함과 담은 항목(profile_cards · profile_card_items). 고칠 때 명함 행을 바꾸고 항목은 지우고 다시 넣는다(몇 줄 안 된다).
// 쓰기는 모두 CardService가 주인의 프로필 행을 잠근 뒤라 한 주인의 저장이 섞이지 않는다. 그래서 여기서는 따로 잠그지 않고,
// 기본 명함을 바꿀 때 옛 기본을 먼저 끄고 새 기본을 켠다(주인마다 기본 하나의 유일 색인 profile_cards_user_id_default_key).
// 명함은 주인만 보므로 탈퇴한 주인은 조회에서 따로 거르지 않는다(CardService가 먼저 프로필을 찾고, 탈퇴한 계정의 프로필은 찾지 않는다).
// 프로필에서 없어진 항목을 가리키는 행 지우기는 profile의 포트 ProfileItemReferences를 여기서 구현한다(profile은 card를 모른다).
// 디스코드 연락처는 프로필이 아니라 연결된 디스코드 계정에서 나오므로(#49) 연결 해제 때 지우기는 user의 포트
// UnlinkedIdentityReferences를 여기서 구현한다(user는 card를 모른다)
@Repository
class JooqCardRepository(private val dslContext: DSLContext) :
    CardRepository,
    ProfileItemReferences,
    UnlinkedIdentityReferences {

    override fun findAllByUser(userId: UserId): List<Card> = cards(
        dslContext.selectFrom(PROFILE_CARDS)
            .where(PROFILE_CARDS.USER_ID.eq(userId))
            .orderBy(PROFILE_CARDS.IS_DEFAULT.desc(), PROFILE_CARDS.POSITION, PROFILE_CARDS.CREATED_AT)
            .fetch(),
    )

    override fun find(cardId: CardId): Card? =
        cards(dslContext.selectFrom(PROFILE_CARDS).where(PROFILE_CARDS.ID.eq(cardId)).fetch()).singleOrNull()

    // 맨 뒤(그 주인의 가장 큰 순서 + 1)에 둔다
    override fun create(card: Card) {
        if (card.isDefault) unsetDefault(card.userId)
        val position = dslContext.select(DSL.coalesce(DSL.max(PROFILE_CARDS.POSITION).plus(1), 0))
            .from(PROFILE_CARDS)
            .where(PROFILE_CARDS.USER_ID.eq(card.userId))
            .fetchSingle()
            .value1()
        dslContext.insertInto(PROFILE_CARDS)
            .set(PROFILE_CARDS.ID, card.id)
            .set(PROFILE_CARDS.USER_ID, card.userId)
            .set(PROFILE_CARDS.NAME, card.name)
            .set(PROFILE_CARDS.IS_DEFAULT, card.isDefault)
            .set(PROFILE_CARDS.POSITION, position)
            .set(PROFILE_CARDS.CREATED_AT, card.createdAt)
            .set(PROFILE_CARDS.UPDATED_AT, card.createdAt)
            .execute()
        insertItems(card)
    }

    override fun update(card: Card, updatedAt: OffsetDateTime) {
        if (card.isDefault) unsetDefault(card.userId)
        dslContext.update(PROFILE_CARDS)
            .set(PROFILE_CARDS.NAME, card.name)
            .set(PROFILE_CARDS.IS_DEFAULT, card.isDefault)
            .set(PROFILE_CARDS.UPDATED_AT, updatedAt)
            .where(PROFILE_CARDS.ID.eq(card.id))
            .execute()
        dslContext.deleteFrom(PROFILE_CARD_ITEMS).where(PROFILE_CARD_ITEMS.CARD_ID.eq(card.id)).execute()
        insertItems(card)
    }

    override fun delete(cardId: CardId) {
        dslContext.deleteFrom(PROFILE_CARDS).where(PROFILE_CARDS.ID.eq(cardId)).execute()
    }

    override fun destroyWithdrawnBefore(before: OffsetDateTime): Int = dslContext.deleteFrom(PROFILE_CARDS)
        .where(PROFILE_CARDS.USER_ID.`in`(DSL.select(USERS.ID).from(USERS).where(USERS.DELETED_AT.lt(before))))
        .execute()

    // 그 주인의 명함에 담긴 프로필 항목(프로젝트는 프로필의 것이 아니라 보지 않는다) 가운데 지금 프로필에 없는 것을 지운다.
    // ProfileService가 프로필 행을 잠근 트랜잭션에서 부른다
    override fun forgetMissing(profile: Profile) {
        val present = CardItem.of(profile).toSet()
        dslContext.select(PROFILE_CARD_ITEMS.CARD_ID, PROFILE_CARD_ITEMS.KIND, PROFILE_CARD_ITEMS.REF)
            .from(PROFILE_CARD_ITEMS)
            .join(PROFILE_CARDS).on(PROFILE_CARDS.ID.eq(PROFILE_CARD_ITEMS.CARD_ID))
            .where(PROFILE_CARDS.USER_ID.eq(profile.userId), PROFILE_CARD_ITEMS.KIND.ne(CardItemKind.PROJECT.name))
            .fetch()
            .filter { CardItem(CardItemKind.valueOf(it.value2()!!), it.value3()) !in present }
            .forEach {
                dslContext.deleteFrom(PROFILE_CARD_ITEMS)
                    .where(
                        PROFILE_CARD_ITEMS.CARD_ID.eq(it.value1()),
                        PROFILE_CARD_ITEMS.KIND.eq(it.value2()),
                        PROFILE_CARD_ITEMS.REF.isNotDistinctFrom(it.value3()),
                    )
                    .execute()
            }
    }

    // 디스코드 연결을 끊으면 그 주인의 모든 명함에서 디스코드 연락처 항목을 지운다. 다른 제공자의 계정은 프로필 항목이 아니다.
    // UserService.unlink가 연결을 끊는 트랜잭션에서 부른다. 명함 쓰기처럼 프로필 행을 먼저 잠가(있으면) 그 사이의 명함 고치기가
    // 끊기 전 프로필로 검사한 디스코드 항목을 다시 넣지 못하게 한다(잠금 순서: 사용자 행 → 프로필 행. 명함 · 프로필 쓰기는 사용자 행을 잠그지 않는다)
    override fun forgetUnlinked(userId: UserId, provider: IdentityProvider) {
        if (provider != IdentityProvider.DISCORD) return
        dslContext.select(PROFILES.USER_ID).from(PROFILES).where(PROFILES.USER_ID.eq(userId)).forUpdate().fetch()
        val discord = CardItem.contact(ContactType.DISCORD)
        dslContext.deleteFrom(PROFILE_CARD_ITEMS)
            .where(
                PROFILE_CARD_ITEMS.CARD_ID.`in`(
                    DSL.select(PROFILE_CARDS.ID).from(PROFILE_CARDS).where(PROFILE_CARDS.USER_ID.eq(userId)),
                ),
                PROFILE_CARD_ITEMS.KIND.eq(discord.kind.name),
                PROFILE_CARD_ITEMS.REF.eq(discord.ref),
            )
            .execute()
    }

    // 그 주인의 기본 명함을 끈다. 새 기본을 켜기 전에 불러 유일 색인에 걸리지 않게 한다
    private fun unsetDefault(userId: UserId) {
        dslContext.update(PROFILE_CARDS)
            .set(PROFILE_CARDS.IS_DEFAULT, false)
            .where(PROFILE_CARDS.USER_ID.eq(userId), PROFILE_CARDS.IS_DEFAULT.isTrue)
            .execute()
    }

    private fun insertItems(card: Card) {
        card.items.forEach {
            dslContext.insertInto(PROFILE_CARD_ITEMS)
                .set(PROFILE_CARD_ITEMS.CARD_ID, card.id)
                .set(PROFILE_CARD_ITEMS.KIND, it.kind.name)
                .set(PROFILE_CARD_ITEMS.REF, it.ref)
                .execute()
        }
    }

    // 담은 항목은 명함마다가 아니라 한 번에 읽어 붙인다
    private fun cards(cardRecords: Result<ProfileCardsRecord>): List<Card> {
        if (cardRecords.isEmpty()) return emptyList()
        val items = dslContext.selectFrom(PROFILE_CARD_ITEMS)
            .where(PROFILE_CARD_ITEMS.CARD_ID.`in`(cardRecords.map { it.id!! }))
            .fetch()
            .groupBy({ it.cardId!! }) { CardItem(CardItemKind.valueOf(it.kind!!), it.ref) }
        return cardRecords.map {
            Card(
                id = it.id!!,
                userId = it.userId!!,
                name = it.name!!,
                isDefault = it.isDefault!!,
                items = items[it.id].orEmpty().toSet(),
                createdAt = it.createdAt!!,
            )
        }
    }
}
