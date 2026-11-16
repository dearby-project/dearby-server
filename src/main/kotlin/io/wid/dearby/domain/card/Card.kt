package io.wid.dearby.domain.card

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.profile.requireText
import io.wid.dearby.domain.profile.trimmedOrNull
import java.time.OffsetDateTime
import java.util.UUID

typealias CardId = UUID

// 명함(docs/api/card.md, 2026-11-16 사용자 결정): 프로필 항목 가운데 건넬 것을 골라 묶은 것. 주인마다 MAX_COUNT_PER_USER장까지 두고
// 그 가운데 하나가 기본 명함이다. profile(담을 항목)과 project(프로젝트 id)를 한 방향으로 참조하고 그 둘은 card를 모른다.
// 불변이고 바꾸기는 메서드가 새 명함을 돌려준다. 칸 규칙은 init이 보므로 copy로도 어길 수 없다(#35).
// name은 주인만 보는 이름이고 한 줄이다. items는 담은 항목(CardItem, 값의 사본이 아니다)이다. 저장된 items에는 프로필에서 없어진
// 항목이 남아 있을 수 있다: 응답에서는 지금 담을 수 있는 항목만 보이고(shown) 프로필을 고칠 때 저장소가 지운다.
// 주인의 명함 수와 기본 명함이 하나인지는 여러 명함을 봐야 해서 application(CardService)과 저장소가 지킨다.
// 지금은 주인만 본다. 건네기와 받은 사람에게 보이기는 다음 단계다
data class Card(
    val id: CardId,
    val userId: UserId,
    val name: String,
    val isDefault: Boolean,
    val items: Set<CardItem>,
    val createdAt: OffsetDateTime,
) {
    init {
        requireText(name, "명함 이름", NAME_MAX)
    }

    /**
     * 보낸 칸만 바꾼 명함(null인 칸은 그대로 둔다). 이름은 앞뒤 공백을 지우고, 항목은 주면 통째로 바꾼다(빈 목록이면 모두 뺀다).
     * available은 지금 담을 수 있는 항목이고 application이 프로필과 프로젝트에서 모아 넘긴다.
     * @throws InvalidInputException 이름이 비었거나 규칙에 맞지 않을 때, 같은 항목이 두 번 들었을 때(CARD_ITEM_DUPLICATED),
     * 프로필에 없는 항목일 때(CARD_ITEM_NOT_IN_PROFILE)
     */
    @Throws(InvalidInputException::class)
    fun edit(name: String?, items: List<CardItem>?, available: List<CardItem>): Card = copy(
        name = if (name == null) this.name else enteredName(name),
        items = if (items == null) this.items else chosen(items, available),
    )

    /**
     * 기본 여부를 바꾼 명함. null이면 그대로, true면 기본 명함이 된다(그때까지의 기본 명함은 저장소가 같은 트랜잭션에서 끈다).
     * 기본이 아닌 명함의 false는 그대로다.
     * @throws ConflictException 기본 명함의 기본을 끄려 할 때(DEFAULT_CARD_REQUIRED). 다른 명함을 기본으로 정해서 바꾼다
     */
    @Throws(ConflictException::class)
    fun changeDefault(default: Boolean?): Card = when {
        default == null || default == isDefault -> this
        default -> copy(isDefault = true)
        else -> throw CardErrors.defaultNotUnsettable(id)
    }

    /**
     * 지울 수 있는지 본다.
     * @throws ConflictException 기본 명함일 때(DEFAULT_CARD_REQUIRED)
     */
    @Throws(ConflictException::class)
    fun requireDeletable() {
        if (isDefault) throw CardErrors.defaultNotDeletable(id)
    }

    // 응답에 실을 항목: 담은 항목 가운데 지금 담을 수 있는 것만, available의 순서(종류 순서, 같은 종류는 프로필의 순서)대로
    fun shown(available: List<CardItem>): List<CardItem> = available.filter { it in items }

    companion object {
        const val NAME_MAX = 30 // profile_cards.name
        const val MAX_COUNT_PER_USER = 5
        const val DEFAULT_NAME = "기본" // 서버가 처음 만들어 두는 기본 명함의 이름. 주인이 바꿀 수 있다

        /**
         * 새 명함. 규칙은 edit와 같다.
         * @throws InvalidInputException edit와 같다
         */
        @Throws(InvalidInputException::class)
        fun create(
            id: CardId,
            userId: UserId,
            name: String?,
            items: List<CardItem>,
            available: List<CardItem>,
            isDefault: Boolean,
            createdAt: OffsetDateTime,
        ) = Card(id, userId, enteredName(name), isDefault, chosen(items, available), createdAt)

        // 주인의 명함을 처음 읽거나 쓸 때 서버가 만드는 빈 기본 명함
        fun emptyDefault(id: CardId, userId: UserId, createdAt: OffsetDateTime) =
            Card(id, userId, DEFAULT_NAME, isDefault = true, items = emptySet(), createdAt = createdAt)

        private fun enteredName(name: String?): String =
            trimmedOrNull(name) ?: throw InvalidInputException("명함 이름을 입력해 주세요")

        private fun chosen(items: List<CardItem>, available: List<CardItem>): Set<CardItem> {
            val chosen = HashSet<CardItem>()
            items.forEach {
                if (!chosen.add(it)) throw CardErrors.itemDuplicated(it)
                if (it !in available) throw CardErrors.itemNotInProfile(it)
            }
            return chosen
        }
    }
}
