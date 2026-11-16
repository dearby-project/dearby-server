package io.wid.dearby.application.card

import io.wid.dearby.domain.card.Card
import io.wid.dearby.domain.card.CardItem

// 명함 만들기 · 고치기에서 보낸 칸. 고치기에서 null인 칸은 보내지 않은 것이라 그대로 둔다. 만들기에서는 name이 꼭 있어야 하고
// items가 null이면 빈 명함, default가 null이면 false다. items는 주면 통째로 바꾼다
data class CardInput(val name: String?, val items: List<CardItem>?, val default: Boolean?)

// 응답으로 그릴 명함: 명함과 지금 보이는 항목(Card.shown, 프로필에서 없어진 항목은 빠진다)
data class CardView(val card: Card, val items: List<CardItem>)
