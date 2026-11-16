package io.wid.dearby.adaptor.web.v1.cards

import io.wid.dearby.application.card.CardService
import io.wid.dearby.application.card.CardView
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.UUID

// 명함(docs/api/card.md). 로그인 필요(@RolesAllowed USER)이고 주인만 다룬다. 건네기와 받은 사람에게 보이기는 다음 단계다.
// 내 목록은 /cards/me(토큰의 사용자), 하나는 /cards/{cardId}다. 문자 그대로의 /me가 /{cardId}보다 먼저 맞는다.
// 프로필이 없으면 모두 404 PROFILE_NOT_FOUND(앱은 프로필 만들기 화면을 띄운다), 없는 명함은 404 CARD_NOT_FOUND,
// 다른 사용자의 명함은 403이다(CardService가 정한다). 모르는 cardId 모양은 400(ApiExceptionHandler)
@RestController
@RequestMapping("/v1/cards")
class CardController(private val cardService: CardService) {

    // 기본 명함이 맨 앞이고 나머지는 만든 순서다. 명함이 없던 주인은 이때 빈 기본 명함이 생긴다
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/me")
    fun list(user: User) = CardListResponse(cardService.list(user.id).map(CardResponse::from))

    // 201과 만든 명함. 주인은 토큰의 사용자이고 이미 5장이면 409 CARD_LIMIT_REACHED
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@RequestBody request: CardRequest, user: User) =
        CardResponse.from(cardService.create(user.id, request.toInput()))

    // 건넬 때 먼저 골라 둘 명함(docs/api/card-exchange.md "먼저 골라 둘 명함"): 그 활동에서 마지막으로 건넨 명함, 없으면 어디서든
    // 마지막으로 건넨 명함, 없으면 기본 명함. 문자 그대로의 /suggested가 /{cardId}보다 먼저 맞는다
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/suggested")
    fun suggested(@RequestParam("activityId", required = false) activityId: UUID?, user: User) =
        CardResponse.from(cardService.suggested(user.id, activityId))

    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/{cardId}")
    fun get(@PathVariable("cardId") cardId: UUID, user: User) = CardResponse.from(cardService.get(user.id, cardId))

    // 보낸 칸만 바꾼다. 본문이 없거나 {}이면 아무것도 바꾸지 않고 200
    @RolesAllowed(UserRole.Name.USER)
    @PatchMapping("/{cardId}")
    fun patch(
        @PathVariable("cardId") cardId: UUID,
        @RequestBody(required = false) request: CardPatchRequest?,
        user: User,
    ) = CardResponse.from(cardService.patch(user.id, cardId, (request ?: CardPatchRequest()).toInput()))

    // 기본 명함은 409 DEFAULT_CARD_REQUIRED. 이 명함을 건넨 기록이 있으면 moveTo(내 다른 명함으로 옮김)나 revoke=true(거둠)를
    // 함께 보내야 하고 없으면 409 CARD_IN_USE다
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/{cardId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(
        @PathVariable("cardId") cardId: UUID,
        @RequestParam("moveTo", required = false) moveTo: UUID?,
        @RequestParam("revoke", required = false) revoke: Boolean?,
        user: User,
    ) = cardService.delete(user.id, cardId, moveTo, revoke == true)
}

data class CardListResponse(val items: List<CardResponse>)

// name은 주인만 보는 이름, default는 기본 명함인지, items는 담은 항목 가운데 지금 프로필에 있는 것(종류 순서, 같은 종류는 프로필의 순서)
data class CardResponse(
    val id: UUID,
    val name: String,
    val default: Boolean,
    val items: List<CardItemBody>,
    val createdAt: OffsetDateTime,
) {
    companion object {
        fun from(cardView: CardView) = with(cardView) {
            CardResponse(
                id = card.id,
                name = card.name,
                default = card.isDefault,
                items = items.map { CardItemBody(it.kind.name, it.ref) },
                createdAt = card.createdAt,
            )
        }
    }
}
