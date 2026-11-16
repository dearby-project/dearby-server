package io.wid.dearby.domain.card

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId

// 명함 오류와 응답의 code(docs/api/card.md "오류"). Card · CardItem의 메서드가 규칙을 어긴 바꾸기를 여기 예외로 거절한다
@Suppress("TooManyFunctions") // 함수 하나가 오류 응답 한 가지다
object CardErrors {
    const val CARD_NOT_FOUND = "CARD_NOT_FOUND"
    const val CARD_LIMIT_REACHED = "CARD_LIMIT_REACHED"
    const val DEFAULT_CARD_REQUIRED = "DEFAULT_CARD_REQUIRED"
    const val CARD_ITEM_INVALID = "CARD_ITEM_INVALID"
    const val CARD_ITEM_DUPLICATED = "CARD_ITEM_DUPLICATED"
    const val CARD_ITEM_NOT_IN_PROFILE = "CARD_ITEM_NOT_IN_PROFILE"
    const val CARD_IN_USE = "CARD_IN_USE"
    const val CARD_EXCHANGE_CODE_INVALID = "CARD_EXCHANGE_CODE_INVALID"
    const val CARD_EXCHANGE_SELF = "CARD_EXCHANGE_SELF"
    const val CARD_EXCHANGE_RATE_LIMITED = "CARD_EXCHANGE_RATE_LIMITED"
    const val RECEIVED_CARD_NOT_FOUND = "RECEIVED_CARD_NOT_FOUND"
    const val GIVEN_CARD_NOT_FOUND = "GIVEN_CARD_NOT_FOUND"
    const val MET_ACTIVITY_NOT_PARTICIPATED = "MET_ACTIVITY_NOT_PARTICIPATED"
    const val GUEST_SESSION_NOT_FOUND = "GUEST_SESSION_NOT_FOUND"
    const val GUEST_SIGN_UP_REQUIRED = "GUEST_SIGN_UP_REQUIRED"
    const val GUEST_CLAIM_INVALID = "GUEST_CLAIM_INVALID"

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

    // 건넨 기록이 있는 명함을 받은 사람들을 어떻게 할지 정하지 않고 지우려 했다(409). moveTo나 revoke를 함께 보낸다
    fun inUse(cardId: CardId, grants: Int) = ConflictException(
        "이 명함을 받은 사람이 있습니다. 다른 명함으로 바꿔 주거나 거둔 뒤 지워 주세요",
        "Card $cardId has $grants grants",
        CARD_IN_USE,
    )

    // 명함을 지우며 건넨 기록을 옮길 곳이 지우는 명함 자신이거나 옮기기와 거두기를 함께 골랐다(400)
    fun deleteDecisionInvalid(cardId: CardId) = InvalidInputException(
        "moveTo에는 다른 명함을 넣고 revoke와 함께 보내지 않습니다",
        "Invalid delete decision for card $cardId",
    )

    // 쓸 수 없는 교환 코드(400): 모르는 코드 · 이미 쓴 코드 · 지난 코드 · 꺼진 코드 · 만든 사람이 없어진 코드를 가르지 않는다
    fun exchangeCodeInvalid(logMessage: String) =
        InvalidInputException("쓸 수 없는 코드입니다. QR을 다시 찍어 주세요", logMessage, CARD_EXCHANGE_CODE_INVALID)

    // 자기 코드를 자기가 찍었다(400). 코드는 쓰지 않은 채 남는다
    fun exchangeWithSelf(userId: UserId) =
        InvalidInputException("내 QR은 내가 찍을 수 없습니다", "Self exchange: $userId", CARD_EXCHANGE_SELF)

    // 내가 받은 명함이 아니거나 없다(404). 다른 사람의 것인지 없는 것인지 가르지 않는다(id가 있다는 것도 알리지 않는다)
    fun receivedNotFound(grantId: CardGrantId) =
        NotFoundException("받은 명함을 찾을 수 없습니다", "Received card not found: $grantId", RECEIVED_CARD_NOT_FOUND)

    // 내가 건넨 기록이 아니거나 없다(404)
    fun givenNotFound(grantId: CardGrantId) =
        NotFoundException("건넨 명함을 찾을 수 없습니다", "Given card not found: $grantId", GIVEN_CARD_NOT_FOUND)

    // 받은 명함에 붙이려는 활동이 내가 참가한 활동이 아니다(400)
    fun metActivityNotParticipated(userId: UserId) = InvalidInputException(
        "내가 참가한 활동만 붙일 수 있습니다",
        "Met activity is not participated by user $userId",
        MET_ACTIVITY_NOT_PARTICIPATED,
    )

    // 게스트 세션 값이 없거나 모르는 값이거나 지났다(404). 웹은 쥐고 있던 값을 버린다
    fun guestSessionNotFound() =
        NotFoundException("게스트 세션을 찾을 수 없습니다", "Guest session not found", GUEST_SESSION_NOT_FOUND)

    // 게스트가 회원만 하는 일(메모, 만난 곳 바꾸기, 나도 명함 주기)을 하려 했다(403). 웹은 가입으로 안내한다
    fun guestSignUpRequired() =
        ForbiddenException("가입한 뒤에 할 수 있습니다", "Guest tried a member-only action", GUEST_SIGN_UP_REQUIRED)

    // 옮길 게스트 세션을 찾지 못했다(400): 모르는 · 지난 세션 값, 모르는 · 이미 쓴 · 지난 · 꺼진 이관 코드를 가르지 않는다
    fun guestClaimInvalid(logMessage: String) =
        InvalidInputException("옮길 수 없습니다. 웹에서 다시 시도해 주세요", logMessage, GUEST_CLAIM_INVALID)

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
