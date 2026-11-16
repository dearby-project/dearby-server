package io.wid.dearby.adaptor.web.v1.cards

import io.wid.dearby.adaptor.web.preferredLanguage
import io.wid.dearby.application.card.CardGrantService
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.Optional
import java.util.UUID

// 받은 명함(연락처함)과 건넨 명함(docs/api/card-exchange.md). 로그인 필요(@RolesAllowed USER)이고 프로필이 없으면 모두 404
// PROFILE_NOT_FOUND다. 주소의 id는 건넨 기록의 id다(명함 id가 아니다). 받은 명함은 받은 사람만, 건넨 명함은 건넨 사람만 다루고
// 그 밖에는 없는 것처럼 404다(RECEIVED_CARD_NOT_FOUND · GIVEN_CARD_NOT_FOUND). 모르는 id 모양은 400(ApiExceptionHandler)
@RestController
@RequestMapping("/v1")
class CardGrantController(private val cardGrantService: CardGrantService, private val uploadService: UploadService) {

    // 최근에 만난 순. activityId를 주면 그 활동에서 만난 것만. 이름 · 소속 · 활동 이름으로 찾기는 지금은 클라이언트가 한다
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/received-cards")
    fun received(
        @RequestParam("activityId", required = false) activityId: UUID?,
        user: User,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ): ReceivedCardListResponse {
        val language = preferredLanguage(acceptLanguage)
        return ReceivedCardListResponse(
            cardGrantService.received(user, activityId).map {
                ReceivedCardSummaryResponse.from(it, uploadService, language)
            },
        )
    }

    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/received-cards/{id}")
    fun receivedOne(
        @PathVariable("id") id: UUID,
        user: User,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ) = ReceivedCardResponse.from(
        cardGrantService.receivedOne(user, id),
        uploadService,
        preferredLanguage(acceptLanguage),
    )

    // 내 메모 · 만난 활동만 고친다. 본문이 없거나 {}이면 아무것도 바꾸지 않고 200
    @RolesAllowed(UserRole.Name.USER)
    @PatchMapping("/received-cards/{id}")
    fun annotate(
        @PathVariable("id") id: UUID,
        @RequestBody(required = false) request: ReceivedCardPatchRequest?,
        user: User,
        @RequestHeader(HttpHeaders.ACCEPT_LANGUAGE, required = false) acceptLanguage: String?,
    ): ReceivedCardResponse {
        val patch = request ?: ReceivedCardPatchRequest()
        return ReceivedCardResponse.from(
            cardGrantService.annotate(user, id, patch.memo?.orElse(""), patch.activityId),
            uploadService,
            preferredLanguage(acceptLanguage),
        )
    }

    // 내 연락처함에서 뺀다. 내가 그 사람에게 건넨 명함은 그대로다
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/received-cards/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun removeReceived(@PathVariable("id") id: UUID, user: User) = cardGrantService.removeReceived(user, id)

    // 최근에 건넨 순. 거둔 기록도 cardId null로 남아 있다
    @RolesAllowed(UserRole.Name.USER)
    @GetMapping("/given-cards")
    fun given(user: User) =
        GivenCardListResponse(cardGrantService.given(user).map { GivenCardResponse.from(it, uploadService) })

    // 그 사람에게 건넨 명함을 내 다른 명함으로 바꾼다(거뒀던 기록이면 다시 건넨다). 받은 사람에게 알리지 않는다
    @RolesAllowed(UserRole.Name.USER)
    @PatchMapping("/given-cards/{id}")
    fun switch(
        @PathVariable("id") id: UUID,
        @RequestBody request: GivenCardPatchRequest,
        user: User,
    ): GivenCardResponse {
        val cardId = request.cardId ?: throw InvalidInputException("cardId를 보내 주세요. 거두려면 DELETE를 씁니다")
        return GivenCardResponse.from(cardGrantService.switch(user, id, cardId), uploadService)
    }

    // 거둔다. 기록은 남고 받은 사람에게는 공개 프로필만 보인다. 받은 사람에게 알리지 않는다
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/given-cards/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revoke(@PathVariable("id") id: UUID, user: User) = cardGrantService.revoke(user, id)
}

// 받은 명함 고치기(PATCH) 본문: 보낸 칸만 바꾼다(프로필 고치기와 같은 방식). memo는 빼면 그대로, null이나 빈 문자열이면 비우고,
// 값이면 바꾼다(300자까지, 줄바꿈 가능). activityId는 빼면 그대로, null이면 만난 활동을 떼고, 값이면 내가 참가한 그 활동을 붙인다
data class ReceivedCardPatchRequest(val memo: Optional<String>? = null, val activityId: Optional<UUID>? = null)

// 건넨 명함 바꾸기(PATCH) 본문: 바꿔 건넬 내 명함
data class GivenCardPatchRequest(val cardId: UUID? = null)
