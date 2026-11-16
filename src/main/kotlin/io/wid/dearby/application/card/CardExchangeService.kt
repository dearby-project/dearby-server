package io.wid.dearby.application.card

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.card.required.CardGrantRepository
import io.wid.dearby.application.card.required.ExchangeCodeRepository
import io.wid.dearby.application.notification.NotificationDraft
import io.wid.dearby.application.notification.NotificationService
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.card.CardErrors
import io.wid.dearby.domain.card.CardId
import io.wid.dearby.domain.card.ExchangeCode
import io.wid.dearby.domain.card.ExchangeCodeStatus
import io.wid.dearby.domain.card.GrantSource
import io.wid.dearby.domain.notification.NotificationType
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.user.User
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

// QR 교환(docs/api/card-exchange.md, 2026-11-16 사용자 결정, dearby-contracts product/02-states-policies.md "QR 교환"):
// QR을 띄우는 사람이 일회용 코드를 받고(issue), 찍은 사람이 그 코드로 교환한다(redeem). 로그인의 인가 코드와 같은 방식이다.
// - 코드는 SecureRandom 256비트를 base64url로 적은 값이고 만든 응답에 한 번만 나간다. 서버에는 SHA-256 해시만 남고 로그에도 남기지 않는다.
// - 만든 사람 · 건넬 명함 · 띄운 활동이 코드에 묶여 있다. 찍은 사람이 보내는 것은 코드와 자기가 건넬 명함뿐이다.
// - 60초 안에 한 번만 쓴다. 쓰기는 조건을 붙인 update 하나(ExchangeCodeRepository.consume)라 동시에 찍어도 한 사람만 된다.
// - 한 사람의 살아 있는 코드는 하나다: 새 코드를 만들면 앞의 안 쓴 코드가 꺼지고, QR 화면을 닫으면 끈다(revokeCurrent).
// - 못 쓰는 코드는 까닭(모름 · 씀 · 지남 · 꺼짐 · 만든 사람 없음)을 가르지 않고 같은 400 CARD_EXCHANGE_CODE_INVALID다.
// - 횟수 제한은 서버 메모리의 고정 창이다(RateWindows): 만들기, 교환하기, 틀린 코드 넣기를 사용자마다 따로 센다.
// 교환은 한 트랜잭션에서 두 방향으로 건넨다(CardGrantService.give). 두 사람의 프로필 행을 사용자 id 순으로 잠가 명함 지우기 · 다른
// 교환과 차례를 정하고 서로 맞물리지 않게 한다.
// 코드를 만든 사람은 누가 찍었는지를 두 길로 안다(2026-11-16 사용자 결정): 코드 상태(current의 redeemedBy)와 알림(CARD_EXCHANGED).
// 알림은 교환 트랜잭션을 끝낸 뒤 남긴다(NotificationService.notify는 트랜잭션 밖에서 부른다). 그래서 redeem에는 @Transactional을
// 붙이지 않고 TransactionTemplate으로 교환만 감싼다. 찍은 사람에게는 알림을 남기지 않는다(스스로 했다)
@Service
class CardExchangeService(
    private val exchangeCodeRepository: ExchangeCodeRepository,
    private val cardGrantRepository: CardGrantRepository,
    private val notificationService: NotificationService,
    private val uploadService: UploadService,
    private val transactionTemplate: TransactionTemplate,
    private val cardService: CardService,
    private val cardGrantService: CardGrantService,
    private val profileService: ProfileService,
    private val activityService: ActivityService,
) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val secureRandom = SecureRandom()
    private val issues = RateWindows(ISSUE_LIMIT, RATE_WINDOW)
    private val redemptions = RateWindows(REDEEM_LIMIT, RATE_WINDOW)
    private val failures = RateWindows(FAILURE_LIMIT, RATE_WINDOW)

    /**
     * QR에 넣을 코드를 만든다. cardId가 없으면 먼저 골라 둘 명함(CardService.suggested)을 건넨다. activityId는 QR을 띄운 활동 화면이고
     * 있는 활동(만든 사람에게 열리는 활동)이기만 하면 된다: 참가 기록은 보지 않는다. 앞서 만든 안 쓴 코드는 꺼진다.
     * @throws TooManyRequestsException 너무 자주 만들었을 때(CARD_EXCHANGE_RATE_LIMITED)
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), 없는 활동일 때, 없는 명함일 때(CARD_NOT_FOUND)
     * @throws ForbiddenException 다른 사용자의 명함일 때
     */
    @Throws(TooManyRequestsException::class, NotFoundException::class, ForbiddenException::class)
    @Transactional
    fun issue(user: User, cardId: CardId?, activityId: ActivityId?): IssuedExchangeCode {
        issues.count(user.id)?.let { throw rateLimited(user.id, "issue", it) }
        profileService.lockedProfileOf(user.id)
        activityId?.let { activityService.get(it, user) }
        val card = (
            if (cardId ==
                null
            ) {
                cardService.suggested(user.id, activityId)
            } else {
                cardService.get(user.id, cardId)
            }
            ).card
        val now = now()
        exchangeCodeRepository.revokeUnused(user.id, now)
        val code = newCode()
        val exchangeCode = ExchangeCode.issue(UUID.randomUUID(), user.id, card.id, activityId, now)
        exchangeCodeRepository.create(exchangeCode, hash(code))
        return IssuedExchangeCode(code, exchangeCode.expiresAt)
    }

    /**
     * 내가 가장 최근에 만든 코드의 상태(QR 화면이 새로 고칠지 정한다). 쓴 코드면 누가 찍었는지와 그 사람과의 지금 건넨 기록 둘의
     * id를 함께 준다(화면이 받은 명함을 열거나 그 자리에서 거둘 수 있다). 내 코드만 보므로 만든 사람에게만 나간다.
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun current(userId: UserId): ExchangeCodeState {
        profileService.profileOf(userId)
        val latest = exchangeCodeRepository.findLatest(userId)
        val status = latest?.status(now()) ?: ExchangeCodeStatus.NONE
        val usedBy = latest?.usedBy?.takeIf { status == ExchangeCodeStatus.USED }
        return ExchangeCodeState(
            status = status,
            expiresAt = latest?.expiresAt.takeIf { status != ExchangeCodeStatus.NONE },
            redeemedBy = usedBy?.let(profileService::findProfile),
            receivedCardId = usedBy?.let { cardGrantRepository.findByPair(it, userId) }?.id,
            givenCardId = usedBy?.let { cardGrantRepository.findByPair(userId, it) }?.id,
        )
    }

    /**
     * 내 안 쓴 코드를 끈다(QR 화면을 닫을 때). 끌 것이 없어도 그대로 끝낸다.
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun revokeCurrent(userId: UserId) {
        profileService.lockedProfileOf(userId)
        exchangeCodeRepository.revokeUnused(userId, now())
    }

    /**
     * 코드를 써서 교환한다: 코드를 만든 사람은 코드에 묶인 명함을 나에게, 나는 내 명함(cardId, 없으면 먼저 골라 둘 명함)을 그 사람에게
     * 건넨다. 건넨 길은 QR, 만난 시각은 지금, 활동은 코드에 묶인 활동이다. 이미 건넨 사이면 그 기록을 바꾼다(CardGrant.givenAgain).
     * 코드보다 먼저 보는 것(프로필, 내 명함)이 틀리면 코드는 쓰지 않은 채 남는다. 돌려주는 것은 내가 방금 받은 명함이다.
     * @throws TooManyRequestsException 너무 자주 교환했거나 틀린 코드를 여러 번 넣었을 때(CARD_EXCHANGE_RATE_LIMITED)
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), 없는 명함일 때(CARD_NOT_FOUND)
     * @throws ForbiddenException 다른 사용자의 명함일 때
     * @throws InvalidInputException 쓸 수 없는 코드일 때(CARD_EXCHANGE_CODE_INVALID), 내가 만든 코드일 때(CARD_EXCHANGE_SELF)
     */
    @Throws(
        TooManyRequestsException::class,
        NotFoundException::class,
        ForbiddenException::class,
        InvalidInputException::class,
    )
    fun redeem(user: User, code: String, cardId: CardId?): ReceivedCardView {
        failures.full(user.id)?.let { throw rateLimited(user.id, "failures", it) }
        redemptions.count(user.id)?.let { throw rateLimited(user.id, "redeem", it) }
        val exchanged = transactionTemplate.execute { exchange(user, code, cardId) }!!
        notificationService.notify(exchanged.issuerId, exchanged.notification)
        return exchanged.received
    }

    // 교환의 트랜잭션 부분. 받은 명함과, 커밋 뒤 코드를 만든 사람에게 남길 알림을 돌려준다
    private fun exchange(user: User, code: String, cardId: CardId?): Exchanged {
        val redeemer = profileService.profileOf(user.id)
        val now = now()
        val exchangeCode = code.takeIf { it.length in 1..CODE_MAX }?.let { exchangeCodeRepository.findByHash(hash(it)) }
            ?.takeIf { it.usable(now) }
            ?: throw failed(user.id, "unknown or unusable")
        if (exchangeCode.userId == user.id) throw CardErrors.exchangeWithSelf(user.id)
        lockBoth(exchangeCode.userId, user.id)
        val own = (
            if (cardId ==
                null
            ) {
                cardService.suggested(user.id, exchangeCode.activityId)
            } else {
                cardService.get(user.id, cardId)
            }
            ).card
        if (!exchangeCodeRepository.consume(exchangeCode.id, user.id, now)) throw failed(user.id, "lost the race")
        val received = cardGrantService.give(
            exchangeCode.userId,
            user.id,
            exchangeCode.cardId,
            GrantSource.QR,
            exchangeCode.activityId,
            now,
        )
        val given = cardGrantService.give(
            user.id,
            exchangeCode.userId,
            own.id,
            GrantSource.QR,
            exchangeCode.activityId,
            now,
        )
        return Exchanged(
            received = cardGrantService.receivedOne(user, received),
            issuerId = exchangeCode.userId,
            notification = exchangedNotification(
                redeemer,
                exchangeCode,
                issuerReceived = given,
                issuerGiven = received,
            ),
        )
    }

    // 코드를 만든 사람에게 남길 알림: 찍은 사람의 닉네임과 사진(늘 보이는 것)만 쓴다. 찍은 사람이 건넨 명함의 id · 이름은 싣지 않는다.
    // data의 두 id는 만든 사람 쪽에서 본 건넨 기록이다: 받은 명함(누르면 연다)과 건넨 명함(그 자리에서 거둘 수 있다).
    // activityId는 QR을 띄운 활동이다(이 종류를 모르는 옛 앱은 그 활동 상세를 연다)
    private fun exchangedNotification(
        redeemer: Profile,
        exchangeCode: ExchangeCode,
        issuerReceived: UUID,
        issuerGiven: UUID,
    ) = NotificationDraft(
        type = NotificationType.CARD_EXCHANGED,
        subject = redeemer.name,
        message = "${redeemer.name}님과 명함을 교환했어요",
        pushTitle = "${redeemer.name}님과 명함을 교환했어요",
        pushBody = "받은 명함을 확인해 보세요",
        activityId = exchangeCode.activityId,
        iconUrl = uploadService.publicUrl(redeemer.imageKey),
        data = mapOf(
            "receivedCardId" to issuerReceived.toString(),
            "givenCardId" to issuerGiven.toString(),
            "handle" to redeemer.handle,
        ),
    )

    // 하루 한 번 파기: 끝난 지 하루 지난 코드(쓴 것 · 끈 것 · 지난 것 모두). 상태 보기는 가장 최근 코드만 보므로 하루면 넉넉하다
    @Transactional
    fun destroyExpired(at: OffsetDateTime) {
        val destroyed = exchangeCodeRepository.deleteExpiredBefore(at - CODE_RETENTION)
        log.info("Retention card exchange codes: destroyed {} codes", destroyed)
    }

    // 두 사람의 프로필 행을 사용자 id 순으로 잠근다. 코드를 만든 사람의 프로필이 그 사이 없어졌으면(탈퇴) 못 쓰는 코드다
    private fun lockBoth(issuerId: UserId, redeemerId: UserId) {
        listOf(issuerId, redeemerId).sorted().forEach {
            try {
                profileService.lockedProfileOf(it)
            } catch (e: NotFoundException) {
                if (it == redeemerId) throw e
                throw failed(redeemerId, "issuer gone")
            }
        }
    }

    // 틀린 코드 넣기를 세고 같은 오류를 만든다. 코드 값은 로그에 남기지 않는다
    private fun failed(userId: UserId, reason: String): InvalidInputException {
        failures.count(userId)
        return CardErrors.exchangeCodeInvalid("Card exchange code rejected for user $userId: $reason")
    }

    private fun rateLimited(userId: UserId, what: String, retryAfter: Duration) = TooManyRequestsException(
        "명함 교환을 너무 자주 시도했습니다. 잠시 뒤 다시 시도해 주세요",
        "Card exchange rate limited ($what): $userId",
        CardErrors.CARD_EXCHANGE_RATE_LIMITED,
        retryAfter,
    )

    private fun newCode(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(CODE_BYTES).also(secureRandom::nextBytes))

    private fun hash(code: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.toByteArray(StandardCharsets.UTF_8)))

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private class Exchanged(val received: ReceivedCardView, val issuerId: UserId, val notification: NotificationDraft)

    private companion object {
        const val CODE_BYTES = 32 // 256비트. base64url로 43자
        const val CODE_MAX = 200 // 이보다 긴 값은 해시하지 않고 틀린 코드로 본다

        // 횟수 제한(기본값, 확인 필요): 사용자마다 10분 고정 창. 만들기는 화면이 60초마다 새로 받고 찍힐 때마다 또 받으므로 넉넉히 둔다
        val RATE_WINDOW: Duration = Duration.ofMinutes(10)
        const val ISSUE_LIMIT = 60
        const val REDEEM_LIMIT = 60
        const val FAILURE_LIMIT = 10 // 틀린 코드를 이만큼 넣으면 그 창이 끝날 때까지 교환을 막는다

        val CODE_RETENTION: Duration = Duration.ofDays(1)
    }
}
