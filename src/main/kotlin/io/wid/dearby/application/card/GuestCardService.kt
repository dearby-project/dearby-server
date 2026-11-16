package io.wid.dearby.application.card

import io.wid.dearby.application.card.required.CardGrantRepository
import io.wid.dearby.application.card.required.ExchangeCodeRepository
import io.wid.dearby.application.card.required.GuestSessionRepository
import io.wid.dearby.application.notification.NotificationDraft
import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.card.CardErrors
import io.wid.dearby.domain.card.CardGrant
import io.wid.dearby.domain.card.CardGrantId
import io.wid.dearby.domain.card.ExchangeCode
import io.wid.dearby.domain.card.GuestClaimCode
import io.wid.dearby.domain.card.GuestSession
import io.wid.dearby.domain.card.GuestSessionId
import io.wid.dearby.domain.notification.NotificationType
import io.wid.dearby.domain.user.User
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 게스트(가입하지 않은 사람)가 웹에서 명함을 받는다(docs/api/card-exchange.md "게스트", 2026-11-16 사용자 결정,
// dearby-contracts product/02-states-policies.md "QR 교환").
// - 로그인하지 않은 사람이 일회용 코드를 쓰면(redeem) 게스트 세션을 만들고(이미 있으면 그것을 쓴다) "이 세션이 이 명함을 받았다"를
//   건넨 기록(CardGrant.guestSessionId)으로 남긴다. 세션 값은 무작위 256비트이고 만든 응답에 한 번만 나간다. 서버에는 해시만 남고
//   개인정보는 담지 않는다. 세션은 맞는 코드가 쓰일 때만 생긴다: 코드 없이 세션만 만드는 길은 없다.
// - 게스트는 받은 명함을 읽기만 한다(received · receivedOne). 회원의 받은 명함과 같은 규칙으로 볼 때마다 만든다. 메모 · 만난 곳
//   바꾸기 · 나도 명함 주기는 없다.
// - 가입하면 옮긴다(claim): 세션 값(같은 브라우저) 또는 이관 코드(앱에서 이어받기)로 그 세션이 받은 기록을 모두 그 계정의 받은
//   명함으로 바꾸고 세션을 지운다. 이관 코드는 교환 코드와 같은 방식이다(해시 저장, 한 번, 짧은 수명, 횟수 제한).
// - 가입하지 않은 채 30일이 지난 세션은 받은 기록과 함께 지운다(destroyExpired).
// 횟수 제한은 서버 메모리의 고정 창이다(RateWindows). 게스트에게는 사용자 id가 없어 요청 주소(client)마다 센다
@Service
@Suppress("TooManyFunctions") // 받기 · 읽기 · 이관의 단계마다 함수 하나다
class GuestCardService(
    private val guestSessionRepository: GuestSessionRepository,
    private val exchangeCodeRepository: ExchangeCodeRepository,
    private val cardGrantRepository: CardGrantRepository,
    private val cardGrantService: CardGrantService,
    private val profileService: ProfileService,
    private val notificationService: NotificationService,
    private val transactionTemplate: TransactionTemplate,
) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val redemptions = RateWindows<String>(REDEEM_LIMIT, RATE_WINDOW)
    private val failures = RateWindows<String>(FAILURE_LIMIT, RATE_WINDOW)
    private val claimCodes = RateWindows<GuestSessionId>(CLAIM_CODE_LIMIT, RATE_WINDOW)
    private val claims = RateWindows<UserId>(CLAIM_LIMIT, RATE_WINDOW)
    private val claimFailures = RateWindows<UserId>(CLAIM_FAILURE_LIMIT, RATE_WINDOW)

    /**
     * 게스트가 코드를 써서 QR을 띄운 사람의 명함을 받는다. session(웹이 쥐고 있던 세션 값)이 살아 있는 세션이면 그 세션이 받고,
     * 없거나 모르는 값 · 지난 값이면 새 세션을 만들어 그 값을 함께 돌려준다. 이미 받은 사람의 코드면 그 기록을 바꾼다(처음 만난
     * 시각 · 활동은 그대로). 코드를 만든 사람에게 "가입하지 않은 사람이 내 명함을 받았어요" 알림을 남긴다.
     * @throws TooManyRequestsException 그 주소에서 너무 자주 찍었거나 틀린 코드를 여러 번 넣었을 때(CARD_EXCHANGE_RATE_LIMITED)
     * @throws InvalidInputException 쓸 수 없는 코드일 때(CARD_EXCHANGE_CODE_INVALID)
     */
    @Throws(TooManyRequestsException::class, InvalidInputException::class)
    fun redeem(session: String?, code: String, client: String): GuestRedeemed {
        failures.full(client)?.let { throw rateLimited("guest failures", it) }
        redemptions.count(client)?.let { throw rateLimited("guest redeem", it) }
        val handed = transactionTemplate.execute { receive(session, code, client) }!!
        notificationService.notify(handed.issuerId, handed.notification)
        return handed.redeemed
    }

    /**
     * 그 게스트 세션이 받은 명함: 최근에 만난 순(가벼운 모양).
     * @throws NotFoundException 세션 값이 없거나 모르는 값 · 지난 값일 때(GUEST_SESSION_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun received(session: String?): List<ReceivedCardView> {
        val guestSession = sessionOf(session) ?: throw CardErrors.guestSessionNotFound()
        return cardGrantRepository.findAllReceivedByGuest(guestSession.id)
            .mapNotNull { cardGrantService.guestView(it, detail = false) }
    }

    /**
     * 그 게스트 세션이 받은 명함 하나.
     * @throws NotFoundException 세션을 찾지 못할 때(GUEST_SESSION_NOT_FOUND), 그 세션이 받은 기록이 아니거나 건넨 사람이 탈퇴했을 때
     * (RECEIVED_CARD_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun receivedOne(session: String?, cardGrantId: CardGrantId): ReceivedCardView {
        val guestSession = sessionOf(session) ?: throw CardErrors.guestSessionNotFound()
        return cardGrantRepository.find(cardGrantId)
            ?.takeIf { it.guestSessionId == guestSession.id }
            ?.let { cardGrantService.guestView(it, detail = true) }
            ?: throw CardErrors.receivedNotFound(cardGrantId)
    }

    /**
     * 이관 코드를 만든다("앱에서 이어받기"). 앞서 만든 안 쓴 코드는 꺼진다. 코드는 이 응답에 한 번만 나간다.
     * @throws NotFoundException 세션을 찾지 못할 때(GUEST_SESSION_NOT_FOUND)
     * @throws TooManyRequestsException 너무 자주 만들었을 때(CARD_EXCHANGE_RATE_LIMITED)
     */
    @Throws(NotFoundException::class, TooManyRequestsException::class)
    @Transactional
    fun issueClaimCode(session: String?): IssuedExchangeCode {
        val guestSession = sessionOf(session) ?: throw CardErrors.guestSessionNotFound()
        claimCodes.count(guestSession.id)?.let { throw rateLimited("claim code", it) }
        val now = now()
        guestSessionRepository.revokeClaimCodes(guestSession.id, now)
        val code = OneTimeValues.new()
        val claimCode = GuestClaimCode.issue(UUID.randomUUID(), guestSession.id, now)
        guestSessionRepository.createClaimCode(claimCode, OneTimeValues.hash(code))
        return IssuedExchangeCode(code, claimCode.expiresAt)
    }

    /**
     * 게스트 세션이 받은 명함을 모두 내 받은 명함으로 옮긴다(이관). 세션은 code(이관 코드, 한 번만 쓴다)가 있으면 그것으로, 없으면
     * session(세션 값)으로 찾는다. 옮긴 뒤 세션은 지운다(같은 값 · 코드로 다시 옮길 수 없다).
     * - 내가 그 사람의 명함을 받은 적이 없으면 그 기록의 받은 쪽이 나로 바뀐다(id · 만난 시각 · 활동 그대로).
     * - 이미 받았으면 내 기록에 합치고(CardGrant.absorbing: 처음 만난 시각 · 활동은 이른 쪽) 게스트의 기록은 지운다.
     * - 내가 띄운 QR을 게스트로 찍어 받은 내 명함은 버린다.
     * 돌려주는 것은 옮겨진 받은 명함의 id다. 코드보다 먼저 보는 것(프로필)이 틀리면 코드는 쓰지 않은 채 남는다.
     * @throws TooManyRequestsException 너무 자주 불렀거나 틀린 값을 여러 번 넣었을 때(CARD_EXCHANGE_RATE_LIMITED)
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND)
     * @throws InvalidInputException 옮길 세션을 찾지 못할 때(GUEST_CLAIM_INVALID)
     */
    @Throws(TooManyRequestsException::class, NotFoundException::class, InvalidInputException::class)
    fun claim(user: User, session: String?, code: String?): List<CardGrantId> {
        claimFailures.full(user.id)?.let { throw rateLimited("claim failures", it) }
        claims.count(user.id)?.let { throw rateLimited("claim", it) }
        return transactionTemplate.execute { move(user, session, code) }!!
    }

    // 하루 한 번 파기: 가입하지 않은 채 30일이 지난 세션(받은 기록과 이관 코드는 FK cascade로 함께), 끝난 지 하루 지난 이관 코드
    @Transactional
    fun destroyExpired(at: OffsetDateTime) {
        val codes = guestSessionRepository.deleteClaimCodesExpiredBefore(at - CODE_RETENTION)
        val sessions = guestSessionRepository.deleteExpiredBefore(at)
        log.info("Retention guest sessions: destroyed {} sessions, {} claim codes", sessions, codes)
    }

    // 받기의 트랜잭션 부분. 차례: 코드가 쓸 수 있는지 → 만든 사람의 프로필 잠금 → 세션(없으면 만든다) 잠금 → 코드 쓰기 → 건넨 기록
    private fun receive(session: String?, code: String, client: String): Handed {
        val now = now()
        val exchangeCode = OneTimeValues.plausible(code)
            ?.let { exchangeCodeRepository.findByHash(OneTimeValues.hash(it)) }
            ?.takeIf { it.usable(now) }
            ?: throw failed(client, "unknown or unusable")
        try {
            profileService.lockedProfileOf(exchangeCode.userId)
        } catch (_: NotFoundException) {
            throw failed(client, "issuer gone")
        }
        // 그 사이 이관되어 지워진 세션이면 새로 만든다
        val existing = sessionOf(session)?.takeIf { guestSessionRepository.lock(it.id, now) }
        val newSession = if (existing == null) OneTimeValues.new() else null
        val guestSession = existing ?: GuestSession.start(UUID.randomUUID(), now)
        newSession?.let { guestSessionRepository.create(guestSession, OneTimeValues.hash(it)) }
        if (!exchangeCodeRepository.consumeByGuest(exchangeCode.id, guestSession.id, now)) {
            throw failed(client, "lost the race")
        }
        val cardGrant = give(exchangeCode, guestSession.id, now)
        guestSessionRepository.extend(guestSession.id, now + GuestSession.TTL)
        // 저장한 기록을 다시 읽어 그린다(시각이 보기 · 목록과 같은 모양으로 나간다)
        val received = cardGrantRepository.find(cardGrant.id)?.let { cardGrantService.guestView(it, detail = true) }
            ?: throw failed(client, "issuer gone")
        return Handed(
            GuestRedeemed(received, newSession),
            exchangeCode.userId,
            notification(exchangeCode, cardGrant.id),
        )
    }

    // 그 세션에게 건넨 기록이 없으면 만들고 있으면 같은 기록을 고친다(회원에게 건넬 때와 같다)
    private fun give(exchangeCode: ExchangeCode, guestSessionId: GuestSessionId, at: OffsetDateTime): CardGrant {
        val current = cardGrantRepository.findByGuestForUpdate(exchangeCode.userId, guestSessionId)
        if (current == null) {
            val cardGrant = CardGrant.givenToGuest(
                UUID.randomUUID(),
                exchangeCode.userId,
                guestSessionId,
                exchangeCode.cardId,
                exchangeCode.activityId,
                at,
            )
            cardGrantRepository.create(cardGrant, at)
            return cardGrant
        }
        val cardGrant = current.givenAgain(exchangeCode.cardId, current.source, exchangeCode.activityId, at)
        cardGrantRepository.update(cardGrant, at)
        return cardGrant
    }

    // 이관의 트랜잭션 부분. 내 프로필 행 → 세션 행 → 그 세션이 받은 기록 순으로 잠근다
    private fun move(user: User, session: String?, code: String?): List<CardGrantId> {
        profileService.lockedProfileOf(user.id)
        val now = now()
        val guestSessionId = (if (code != null) claimedSession(code, now) else sessionOf(session)?.id)
            ?.takeIf { guestSessionRepository.lock(it, now) }
            ?: throw claimFailed(user.id, "unknown session or code")
        val moved = cardGrantRepository.findAllByGuestForUpdate(guestSessionId).mapNotNull { guest ->
            if (guest.giverId == user.id) {
                cardGrantRepository.delete(guest.id)
                return@mapNotNull null
            }
            val mine = cardGrantRepository.findByPairForUpdate(guest.giverId, user.id)
            if (mine == null) {
                cardGrantRepository.update(guest.claimedBy(user.id), now)
                guest.id
            } else {
                cardGrantRepository.delete(guest.id)
                cardGrantRepository.update(mine.absorbing(guest), now)
                mine.id
            }
        }
        exchangeCodeRepository.moveGuestUse(guestSessionId, user.id)
        guestSessionRepository.delete(guestSessionId)
        log.info("Guest session claimed by user {}: {} cards", user.id, moved.size)
        return moved
    }

    // 이관 코드를 쓰고 그 세션의 id를 준다. 못 쓰는 코드면 null
    private fun claimedSession(code: String, now: OffsetDateTime): GuestSessionId? = OneTimeValues.plausible(code)
        ?.let { guestSessionRepository.findClaimCodeByHash(OneTimeValues.hash(it)) }
        ?.takeIf { it.usable(now) && guestSessionRepository.consumeClaimCode(it.id, now) }
        ?.guestSessionId

    private fun sessionOf(session: String?): GuestSession? =
        OneTimeValues.plausible(session)?.let { guestSessionRepository.findByHash(OneTimeValues.hash(it), now()) }

    // 코드를 만든 사람에게 남길 알림. 게스트에게는 닉네임 · 사진 · 핸들이 없다. 종류는 회원이 받았을 때와 같고(CARD_EXCHANGED,
    // data.kind RECEIVED) data.guest로 가른다. givenCardId로 그 자리에서 거둘 수 있다
    private fun notification(exchangeCode: ExchangeCode, givenCardId: CardGrantId) = NotificationDraft(
        type = NotificationType.CARD_EXCHANGED,
        subject = GUEST_NAME,
        message = "${GUEST_NAME}이 내 명함을 받았어요",
        pushTitle = "${GUEST_NAME}이 내 명함을 받았어요",
        pushBody = "모르는 사람이면 건넨 명함을 거둘 수 있어요",
        activityId = exchangeCode.activityId,
        data = mapOf("kind" to "RECEIVED", "guest" to "true", "givenCardId" to givenCardId.toString()),
    )

    // 틀린 코드 넣기를 세고 회원과 같은 오류를 만든다. 코드 값은 로그에 남기지 않는다
    private fun failed(client: String, reason: String): InvalidInputException {
        failures.count(client)
        return CardErrors.exchangeCodeInvalid("Card exchange code rejected for guest: $reason")
    }

    private fun claimFailed(userId: UserId, reason: String): InvalidInputException {
        claimFailures.count(userId)
        return CardErrors.guestClaimInvalid("Guest claim rejected for user $userId: $reason")
    }

    private fun rateLimited(what: String, retryAfter: Duration) = TooManyRequestsException(
        "너무 자주 시도했습니다. 잠시 뒤 다시 시도해 주세요",
        "Card exchange rate limited ($what)",
        CardErrors.CARD_EXCHANGE_RATE_LIMITED,
        retryAfter,
    )

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private class Handed(val redeemed: GuestRedeemed, val issuerId: UserId, val notification: NotificationDraft)

    private companion object {
        const val GUEST_NAME = "가입하지 않은 사람"

        // 횟수 제한(기본값, 확인 필요): 10분 고정 창. 게스트의 받기는 요청 주소마다 센다. 웹 서버(BFF)나 프록시를 거치면 여러 사람이
        // 한 주소로 보이므로 넉넉히 둔다(행사장에서 여러 사람이 한꺼번에 찍는다)
        val RATE_WINDOW: Duration = Duration.ofMinutes(10)
        const val REDEEM_LIMIT = 600
        const val FAILURE_LIMIT = 100 // 한 주소에서 틀린 코드를 이만큼 넣으면 그 창이 끝날 때까지 게스트의 받기를 막는다
        const val CLAIM_CODE_LIMIT = 10 // 한 세션이 이관 코드를 만드는 횟수
        const val CLAIM_LIMIT = 30 // 한 사용자의 옮기기 요청(성공 · 실패 모두)
        const val CLAIM_FAILURE_LIMIT = 10 // 틀린 세션 값 · 이관 코드를 이만큼 넣으면 그 창이 끝날 때까지 옮기기를 막는다

        val CODE_RETENTION: Duration = Duration.ofDays(1)
    }
}
