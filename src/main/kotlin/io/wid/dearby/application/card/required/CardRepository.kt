package io.wid.dearby.application.card.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.card.Card
import io.wid.dearby.domain.card.CardId
import java.time.OffsetDateTime

// 명함 저장소. 명함(profile_cards)과 담은 항목(profile_card_items)을 한 묶음으로 읽고 쓴다. 구현은 adaptor/persistence.
// 하나 찾기는 id로만 찾고 누가 다룰 수 있는지(인가)는 CardService가 정한다. 쓰기는 모두 CardService가 주인의 프로필 행을 잠근 뒤에
// 부르므로 한 주인의 쓰기가 섞이지 않는다
interface CardRepository {

    // 그 주인의 명함: 기본 명함이 맨 앞이고 나머지는 만든 순서다
    fun findAllByUser(userId: UserId): List<Card>

    // 주인과 관계없이 id로 찾는다. 없으면 null
    fun find(cardId: CardId): Card?

    // 그 주인의 명함 맨 뒤에 만든다. 기본 명함으로 만들면 그때까지의 기본 명함을 먼저 끈다. 만든 · 고친 시각은 card.createdAt
    fun create(card: Card)

    // 이름 · 기본 여부를 바꾸고 항목은 지우고 다시 넣는다. 기본 명함이 됐으면 그때까지의 기본 명함을 먼저 끈다
    fun update(card: Card, updatedAt: OffsetDateTime)

    // 명함과 담은 항목(FK cascade)을 지운다
    fun delete(cardId: CardId)

    // before 전에 탈퇴한 계정의 명함을 지우고 그 수를 돌려준다
    fun destroyWithdrawnBefore(before: OffsetDateTime): Int
}
