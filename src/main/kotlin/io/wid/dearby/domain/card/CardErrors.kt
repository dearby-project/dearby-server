package io.wid.dearby.domain.card

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId

// 명함 오류와 응답의 code(docs/api/card.md "오류"). Card · CardItem의 메서드가 규칙을 어긴 바꾸기를 여기 예외로 거절한다
object CardErrors {
    const val CARD_NOT_FOUND = "CARD_NOT_FOUND"
    const val CARD_LIMIT_REACHED = "CARD_LIMIT_REACHED"
    const val DEFAULT_CARD_REQUIRED = "DEFAULT_CARD_REQUIRED"
    const val CARD_ITEM_INVALID = "CARD_ITEM_INVALID"
    const val CARD_ITEM_DUPLICATED = "CARD_ITEM_DUPLICATED"
    const val CARD_ITEM_NOT_IN_PROFILE = "CARD_ITEM_NOT_IN_PROFILE"

    fun notFound(cardId: CardId) = NotFoundException("명함을 찾을 수 없습니다", "Card not found: $cardId", CARD_NOT_FOUND)

    // 다른 사용자의 명함(403). 프로젝트와 같이 없는 것(404)과 가른다
    fun notOwned(cardId: CardId, userId: UserId) =
        ForbiddenException("이 명함을 다룰 수 없습니다", "Card $cardId is not owned by user $userId")

    // 명함이 이미 상한만큼 있다(409). 기본 명함도 센다
    fun limitReached(userId: UserId) = ConflictException(
        "명함은 ${Card.MAX_COUNT_PER_USER}장까지 만들 수 있습니다",
        "Card limit reached: $userId",
        CARD_LIMIT_REACHED,
    )

    // 기본 명함을 지우려 했다(409). 다른 명함을 기본으로 정한 뒤 지운다
    fun defaultNotDeletable(cardId: CardId) = ConflictException(
        "기본 명함은 지울 수 없습니다. 다른 명함을 기본으로 정한 뒤 지워 주세요",
        "Default card cannot be deleted: $cardId",
        DEFAULT_CARD_REQUIRED,
    )

    // 기본 명함의 기본을 끄려 했다(409). 기본 명함은 다른 명함을 기본으로 정해서 바꾼다
    fun defaultNotUnsettable(cardId: CardId) = ConflictException(
        "기본 명함은 하나 있어야 합니다. 다른 명함을 기본으로 정해 주세요",
        "Default card cannot be unset: $cardId",
        DEFAULT_CARD_REQUIRED,
    )

    // 모르는 종류(400)
    fun unknownItemKind() = InvalidInputException("모르는 명함 항목 종류입니다", "Unknown card item kind", CARD_ITEM_INVALID)

    // ref가 있어야 하는 종류에 없거나 없어야 하는 종류에 있다(400)
    fun itemInvalid(kind: CardItemKind) = InvalidInputException(
        if (kind.hasRef) "명함 항목 ${kind.name}에는 ref가 있어야 합니다" else "명함 항목 ${kind.name}에는 ref를 넣을 수 없습니다",
        "Invalid ref for card item $kind",
        CARD_ITEM_INVALID,
    )

    // 같은 항목을 두 번 넣었다(400)
    fun itemDuplicated(item: CardItem) = InvalidInputException(
        "같은 명함 항목이 두 번 들어 있습니다: ${item.kind.name}",
        "Duplicated card item ${item.kind}",
        CARD_ITEM_DUPLICATED,
    )

    // 프로필(프로젝트 포함)에 없는 항목을 담으려 했다(400): 값이 없는 항목, 없는 종류 · 주소 · 현직업 · 프로젝트
    fun itemNotInProfile(item: CardItem) = InvalidInputException(
        "프로필에 없는 항목은 명함에 담을 수 없습니다: ${item.kind.name}",
        "Card item ${item.kind} is not in profile",
        CARD_ITEM_NOT_IN_PROFILE,
    )
}
