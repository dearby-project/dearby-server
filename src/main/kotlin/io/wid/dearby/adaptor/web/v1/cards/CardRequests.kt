package io.wid.dearby.adaptor.web.v1.cards

import io.wid.dearby.application.card.CardInput
import io.wid.dearby.domain.card.CardErrors
import io.wid.dearby.domain.card.CardItem
import io.wid.dearby.domain.card.CardItemKind
import java.util.Optional

// 명함 만들기(POST) 본문(docs/api/card.md). name은 꼭 넣는다(빼거나 null이면 400). items를 빼거나 null이면 빈 명함이고,
// default를 빼거나 null이면 false다. 나머지 규칙은 Card.create가 확인한다
data class CardRequest(val name: String? = null, val items: List<CardItemBody>? = null, val default: Boolean? = null) {
    fun toInput() = CardInput(name.orEmpty(), items.orEmpty().map(CardItemBody::toCardItem), default)
}

// 고치기(PATCH) 본문: 보낸 칸만 바꾼다. 프로필 고치기(ProfilePatchRequest)와 같은 방식이다: 칸마다 안 보냄(null) · null을 보냄
// (Optional.empty) · 값으로 나뉜다. name에 null을 보내면 빈 이름으로 넘겨 400이 되고, items에 null을 보내면 빈 배열처럼 모두 뺀다.
// default는 안 보냄과 null을 가르지 않는다: 둘 다 그대로 둔다
data class CardPatchRequest(
    val name: Optional<String>? = null,
    val items: Optional<List<CardItemBody>>? = null,
    val default: Boolean? = null,
) {
    fun toInput() = CardInput(
        name = name?.orElse(""),
        items = items?.orElse(emptyList())?.map(CardItemBody::toCardItem),
        default = default,
    )
}

// 요청과 응답이 같은 모양이다. kind는 대문자 이름(REAL_NAME · CURRENT_JOB …), ref는 여러 개일 수 있는 종류에서 어느 것인지이고
// 하나뿐인 종류는 null이다
data class CardItemBody(val kind: String, val ref: String? = null) {
    // 모르는 종류와 ref가 종류에 맞지 않는 항목은 400 CARD_ITEM_INVALID
    fun toCardItem(): CardItem {
        val cardItemKind = CardItemKind.entries.firstOrNull { it.name == kind } ?: throw CardErrors.unknownItemKind()
        return CardItem.entered(cardItemKind, ref)
    }
}
