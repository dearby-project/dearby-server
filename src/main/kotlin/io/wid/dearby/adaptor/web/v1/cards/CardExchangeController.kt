package io.wid.dearby.adaptor.web.v1.cards

import io.wid.dearby.adaptor.web.preferredLanguage
import io.wid.dearby.application.card.CardExchangeService
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// QR 교환(docs/api/card-exchange.md). 로그인 필요(@RolesAllowed USER)이고 프로필이 없으면 모두 404 PROFILE_NOT_FOUND다.
// 코드는 주소(경로 · 쿼리)로 받지 않는다: 교환은 본문으로만 받고, 만든 사람의 코드는 값이 아니라 /current로 가리킨다
// (README "기록에 남기지 않을 값은 주소에 넣지 않는다")
@RestController
@RequestMapping("/v1")
class CardExchangeController(
    private val cardExchangeService: CardExchangeService,
    private val uploadService: UploadService,
) {

    // QR에 넣을 일회용 코드를 만든다. 본문이 없거나 {}이면 먼저 골라 둘 명함, 활동 없음. 앞서 만든 안 쓴 코드는 꺼진다
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/card-exchange-codes")
    @ResponseStatus(HttpStatus.CREATED)
    fun issue(@RequestBody(required = false) request: ExchangeCodeRequest?, user: User) =
        ExchangeCodeResponse.from(cardExchangeService.issue(user, request?.cardId, request?.activityId))

    // 내 가장 최근 코드의 상태(ACTIVE · USED · EXPIRED · NONE). QR 화면이 USED · EXPIRED면 새 코드를 받는다.
    // USED면 누가 찍었는지(redeemedBy)와 그 사람과의 받은 명함 · 건넨 명함 id를 함께 준다
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/card-exchange-codes/current")
    fun current(user: User) = ExchangeCodeStateResponse.from(cardExchangeService.current(user.id), uploadService)

    // QR 화면을 닫을 때: 내 안 쓴 코드를 끈다
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/card-exchange-codes/current")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revoke(user: User) = cardExchangeService.revokeCurrent(user.id)

    // 찍은 코드로 교환한다. 200과 방금 받은 명함
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/card-exchanges")
    fun redeem(
        @RequestBody request: CardExchangeRequest,
        user: User,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ) = ReceivedCardResponse.from(
        cardExchangeService.redeem(user, request.code.orEmpty(), request.cardId),
        uploadService,
        preferredLanguage(acceptLanguage),
    )
}

// cardId: 건넬 내 명함(빼거나 null이면 먼저 골라 둘 명함). activityId: QR을 띄운 활동 화면(빼거나 null이면 활동 밖)
data class ExchangeCodeRequest(val cardId: UUID? = null, val activityId: UUID? = null)

// code: QR에서 읽은 코드(빠졌거나 비었으면 못 쓰는 코드와 같은 400). cardId: 내가 건넬 명함(빼거나 null이면 먼저 골라 둘 명함)
data class CardExchangeRequest(val code: String? = null, val cardId: UUID? = null)
