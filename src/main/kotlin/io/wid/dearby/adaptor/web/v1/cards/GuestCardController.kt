package io.wid.dearby.adaptor.web.v1.cards

import io.wid.dearby.adaptor.web.preferredLanguage
import io.wid.dearby.application.card.GuestCardService
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.card.CardErrors
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 게스트(가입하지 않은 사람)의 명함 받기와 가입한 뒤 옮기기(docs/api/card-exchange.md "게스트").
// 게스트의 경로는 로그인 없이 부르고(@PermitAll) 게스트 세션 값을 X-Guest-Session 헤더로 받는다. 세션 값은 주소(경로 · 쿼리)로 받지
// 않는다(README "기록에 남기지 않을 값은 주소에 넣지 않는다"). 헤더가 없거나 모르는 값 · 지난 값이면 404 GUEST_SESSION_NOT_FOUND다
// (받기만 새 세션을 만든다). 토큰이 함께 와도 게스트의 경로는 토큰을 보지 않는다.
// 옮기기(POST /v1/guest/claims)만 로그인한 회원이 부른다
@RestController
@RequestMapping("/v1/guest")
class GuestCardController(private val guestCardService: GuestCardService, private val uploadService: UploadService) {

    // 찍은 코드로 QR을 띄운 사람의 명함을 받는다. 세션이 없으면 만들어 session에 그 값을 준다(이미 있던 세션이면 null)
    @PermitAll
    @PostMapping("/card-exchanges")
    fun redeem(
        @RequestBody request: CardExchangeRequest,
        @RequestHeader(GUEST_SESSION, required = false) session: String?,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
        httpServletRequest: HttpServletRequest,
    ): GuestRedeemedResponse {
        val redeemed = guestCardService.redeem(session, request.code.orEmpty(), httpServletRequest.remoteAddr)
        return GuestRedeemedResponse(
            session = redeemed.newSession,
            receivedCard = GuestReceivedCardResponse.from(
                redeemed.received,
                uploadService,
                preferredLanguage(acceptLanguage),
            ),
        )
    }

    // 최근에 만난 순
    @PermitAll
    @GetMapping("/received-cards")
    fun received(
        @RequestHeader(GUEST_SESSION, required = false) session: String?,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ): GuestReceivedCardListResponse {
        val language = preferredLanguage(acceptLanguage)
        return GuestReceivedCardListResponse(
            guestCardService.received(session).map {
                GuestReceivedCardSummaryResponse.from(it, uploadService, language)
            },
        )
    }

    @PermitAll
    @GetMapping("/received-cards/{id}")
    fun receivedOne(
        @PathVariable("id") id: UUID,
        @RequestHeader(GUEST_SESSION, required = false) session: String?,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ) = GuestReceivedCardResponse.from(
        guestCardService.receivedOne(session, id),
        uploadService,
        preferredLanguage(acceptLanguage),
    )

    // 메모 · 만난 곳 바꾸기는 회원만 한다. 게스트에게는 늘 403 GUEST_SIGN_UP_REQUIRED다(웹이 가입으로 안내한다)
    @PermitAll
    @PatchMapping("/received-cards/{id}")
    fun annotate(): Nothing = throw CardErrors.guestSignUpRequired()

    // 나도 명함 주기는 회원만 한다. 게스트에게는 늘 403 GUEST_SIGN_UP_REQUIRED다
    @PermitAll
    @PutMapping("/received-cards/{id}/given-card")
    fun giveBack(): Nothing = throw CardErrors.guestSignUpRequired()

    // "앱에서 이어받기"에 넣을 이관 코드를 만든다. 앞서 만든 안 쓴 코드는 꺼진다
    @PermitAll
    @PostMapping("/claim-codes")
    @ResponseStatus(HttpStatus.CREATED)
    fun issueClaimCode(@RequestHeader(GUEST_SESSION, required = false) session: String?) =
        ExchangeCodeResponse.from(guestCardService.issueClaimCode(session))

    // 게스트 세션이 받은 명함을 로그인한 계정으로 옮긴다. 본문의 code(이관 코드)가 있으면 그것으로, 없으면 X-Guest-Session의 세션으로
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping("/claims")
    fun claim(
        @RequestBody(required = false) request: GuestClaimRequest?,
        @RequestHeader(GUEST_SESSION, required = false) session: String?,
        user: User,
    ) = GuestClaimResponse(guestCardService.claim(user, session, request?.code))

    private companion object {
        const val GUEST_SESSION = "X-Guest-Session"
    }
}

// code: 이관 코드(앱 링크 /claim#<코드>에서 읽은 값). 빼거나 null이면 X-Guest-Session의 세션을 옮긴다
data class GuestClaimRequest(val code: String? = null)

// 옮겨진 받은 명함의 id(GET /v1/received-cards/{id})
data class GuestClaimResponse(val receivedCardIds: List<UUID>)
