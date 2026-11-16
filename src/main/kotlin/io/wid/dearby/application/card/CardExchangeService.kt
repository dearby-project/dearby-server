package io.wid.dearby.application.card

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.block.BlockService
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
import io.wid.dearby.domain.card.CardGrant
import io.wid.dearby.domain.card.CardGrantId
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
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// QR 교환(docs/api/card-exchange.md, 2026-11-16 사용자 결정, dearby-contracts product/02-states-policies.md "QR 교환"):
// QR을 띄우는 사람이 일회용 코드를 받고(issue), 찍은 사람이 그 코드로 띄운 사람의 명함을 받는다(redeem). 로그인의 인가 코드와 같은
// 방식이다. 찍은 사람의 명함은 저절로 건네지지 않는다(2026-11-16 사용자 결정 "내 명함은 내가 고를 때만 나갑니다"): 찍은 사람이
// 받은 명함의 페이지에서 "나도 명함 주기"로 건넨다(giveBack). 받은 적이 있는 상대에게만 줄 수 있다.
// - 코드는 SecureRandom 256비트를 base64url로 적은 값이고 만든 응답에 한 번만 나간다. 서버에는 SHA-256 해시만 남고 로그에도 남기지 않는다.
// - 만든 사람 · 건넬 명함 · 띄운 활동이 코드에 묶여 있다. 찍은 사람이 보내는 것은 코드뿐이다.
// - 60초 안에 한 번만 쓴다. 쓰기는 조건을 붙인 update 하나(ExchangeCodeRepository.consume)라 동시에 찍어도 한 사람만 된다.
// - 한 사람의 살아 있는 코드는 하나다: 새 코드를 만들면 앞의 안 쓴 코드가 꺼지고, QR 화면을 닫으면 끈다(revokeCurrent).
// - 못 쓰는 코드는 까닭(모름 · 씀 · 지남 · 꺼짐 · 만든 사람 없음)을 가르지 않고 같은 400 CARD_EXCHANGE_CODE_INVALID다.
// - 횟수 제한은 서버 메모리의 고정 창이다(RateWindows): 만들기, 찍기, 틀린 코드 넣기, 나도 명함 주기를 사용자마다 따로 센다.
// 찍기와 나도 명함 주기는 건넨 기록을 한 방향씩 만든다(CardGrantService.give). 두 사람의 프로필 행을 사용자 id 순으로 잠가 명함
// 지우기 · 다른 건네기와 차례를 정하고 서로 맞물리지 않게 한다.
// 코드를 만든 사람은 누가 받았는지를 두 길로 안다: 코드 상태(current의 redeemedBy)와 알림. 알림의 종류는 둘 다 CARD_EXCHANGED이고
// data.kind로 가른다(종류를 더하면 notifications의 check 제약을 고치는 마이그레이션이 든다): RECEIVED는 "내 명함을 받았어요"(찍혔을 때),
// GIVEN은 "명함을 줬어요"(상대가 나도 명함 주기를 했을 때).
// 알림은 트랜잭션을 끝낸 뒤 남긴다(NotificationService.notify는 트랜잭션 밖에서 부른다). 그래서 redeem · giveBack에는 @Transactional을
// 붙이지 않고 TransactionTemplate으로 감싼다. 스스로 한 쪽에는 알림을 남기지 않는다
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
    private val blockService: BlockService,
) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val issues = RateWindows<UserId>(ISSUE_LIMIT, RATE_WINDOW)
    private val redemptions = RateWindows<UserId>(REDEEM_LIMIT, RATE_WINDOW)
    private val failures = RateWindows<UserId>(FAILURE_LIMIT, RATE_WINDOW)
    private val givings = RateWindows<UserId>(GIVE_BACK_LIMIT, RATE_WINDOW)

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
        val code = OneTimeValues.new()
        val exchangeCode = ExchangeCode.issue(UUID.randomUUID(), user.id, card.id, activityId, now)
        exchangeCodeRepository.create(exchangeCode, OneTimeValues.hash(code))
        return IssuedExchangeCode(code, exchangeCode.expiresAt)
    }

    /**
     * 내가 가장 최근에 만든 코드의 상태(QR 화면이 새로 고칠지 정한다). 쓴 코드면 누가 찍었는지와 그 사람과의 지금 건넨 기록 둘의
     * id를 함께 준다(화면이 그 자리에서 거두거나, 상대가 나도 명함 주기를 했으면 받은 명함을 연다). 내 코드만 보므로 만든 사람에게만
     * 나간다.
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun current(userId: UserId): ExchangeCodeState {
        profileService.profileOf(userId)
        val latest = exchangeCodeRepository.findLatest(userId)
        val status = latest?.status(now()) ?: ExchangeCodeStatus.NONE
        val usedBy = latest?.usedBy?.takeIf { status == ExchangeCodeStatus.USED }
        val usedByGuest = latest?.usedByGuest?.takeIf { status == ExchangeCodeStatus.USED }
        return ExchangeCodeState(
            status = status,
            expiresAt = latest?.expiresAt.takeIf { status != ExchangeCodeStatus.NONE },
            redeemedBy = usedBy?.let(profileService::findProfile),
            redeemedByGuest = usedByGuest != null,
            receivedCardId = usedBy?.let { cardGrantRepository.findByPair(it, userId) }?.id,
            givenCardId = (
                usedBy?.let { cardGrantRepository.findByPair(userId, it) }
                    ?: usedByGuest?.let { cardGrantRepository.findByGuest(userId, it) }
                )?.id,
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
     * 코드를 써서 QR을 띄운 사람의 명함을 받는다: 코드를 만든 사람이 코드에 묶인 명함을 나에게 건넨다. 내 명함은 건네지지 않는다
     * (giveBack으로 따로 건넨다). 건넨 길은 QR, 만난 시각은 지금, 활동은 코드에 묶인 활동이다. 이미 받은 사이면 그 기록을
     * 바꾼다(CardGrant.givenAgain). 코드보다 먼저 보는 것(프로필)이 틀리면 코드는 쓰지 않은 채 남는다. 돌려주는 것은 방금 받은 명함이다.
     * @throws TooManyRequestsException 너무 자주 찍었거나 틀린 코드를 여러 번 넣었을 때(CARD_EXCHANGE_RATE_LIMITED)
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND)
     * @throws InvalidInputException 쓸 수 없는 코드일 때(CARD_EXCHANGE_CODE_INVALID), 내가 만든 코드일 때(CARD_EXCHANGE_SELF)
     */
    @Throws(TooManyRequestsException::class, NotFoundException::class, InvalidInputException::class)
    fun redeem(user: User, code: String): ReceivedCardView {
        failures.full(user.id)?.let { throw rateLimited(user.id, "failures", it) }
        redemptions.count(user.id)?.let { throw rateLimited(user.id, "redeem", it) }
        val handed = transactionTemplate.execute { receive(user, code) }!!
        handed.notification?.let { notificationService.notify(handed.notifiedId, it) }
        return handed.received
    }

    /**
     * 나도 명함 주기: 내가 받은 명함(receivedCardId)을 건넨 사람에게 내 명함을 건넨다. 받은 적이 있는 상대에게만 줄 수 있다(받은 기록이
     * 내 연락처함에 있어야 한다. 상대가 거둔 기록이어도 된다). 받은 직후가 아니어도 된다.
     * - 건넨 적이 없거나 거뒀던 상대: cardId(없으면 먼저 골라 둘 명함: 받을 때의 활동에서 마지막으로 건넨 명함 → 마지막으로 건넨 명함 →
     *   기본 명함)를 건네고 상대에게 알림을 남긴다. 새 기록의 만난 시각 · 활동은 내가 받은 기록의 것(QR 때의 것)과 같다.
     * - 이미 건넨 상태: cardId가 있으면 그 명함으로 바꾸고(CardGrantService.switch와 같다) 없으면 그대로 둔다. 알림은 남기지 않는다.
     * 돌려주는 것은 그 받은 명함이다(given이 채워진다).
     * @throws TooManyRequestsException 너무 자주 건넸을 때(CARD_EXCHANGE_RATE_LIMITED)
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), 내가 받은 기록이 아니거나 건넨 사람이 탈퇴했을 때
     * (RECEIVED_CARD_NOT_FOUND), 없는 명함일 때(CARD_NOT_FOUND)
     * @throws ForbiddenException 다른 사용자의 명함일 때
     */
    @Throws(TooManyRequestsException::class, NotFoundException::class, ForbiddenException::class)
    fun giveBack(user: User, receivedCardId: CardGrantId, cardId: CardId?): ReceivedCardView {
        givings.count(user.id)?.let { throw rateLimited(user.id, "give back", it) }
        val handed = transactionTemplate.execute { handBack(user, receivedCardId, cardId) }!!
        handed.notification?.let { notificationService.notify(handed.notifiedId, it) }
        return handed.received
    }

    /**
     * 활동의 참가자 목록에서 건네기(docs/api/card-exchange.md "참가자 목록에서 건네기"): 같은 활동에서 목록에 보이는 상대(receiverId)에게
     * 내 명함을 건넨다. 건넨 길은 PARTICIPANT_LIST, 활동은 그 활동이다(받은 사람의 만난 활동도 처음 건넬 때 그 활동이 된다).
     * check는 두 사람의 프로필 행을 잠근 뒤 같은 트랜잭션 안에서 부른다(목록에 보이는지는 부르는 쪽이 본다).
     * 건넨 적이 없거나 거뒀던 상대면 건네고 상대에게 알림을 남긴다. 이미 건넨 상태면 cardId가 있을 때만 그 명함으로 바꾼다(알림 없음).
     * @return 내가 상대에게 건넨 기록의 id
     * @throws TooManyRequestsException 너무 자주 건넸을 때(CARD_EXCHANGE_RATE_LIMITED)
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), 없는 명함일 때(CARD_NOT_FOUND), 상대의 프로필이 없을 때(notFound)
     * @throws ForbiddenException 다른 사용자의 명함일 때
     */
    @Throws(TooManyRequestsException::class, NotFoundException::class, ForbiddenException::class)
    fun giveInActivity(
        user: User,
        receiverId: UserId,
        cardId: CardId?,
        activityId: ActivityId,
        notFound: () -> Exception,
        check: () -> Unit,
    ): CardGrantId {
        givings.count(user.id)?.let { throw rateLimited(user.id, "give in list", it) }
        val (grantId, notification) = transactionTemplate.execute {
            val giver = profileService.profileOf(user.id)
            lockBoth(receiverId, user.id, notFound)
            check()
            val current = cardGrantRepository.findByPair(user.id, receiverId)
            if (current == null || current.revoked) {
                val own = cardId?.let { cardService.get(user.id, it) } ?: cardService.suggested(user.id, activityId)
                val given = cardGrantService.give(
                    user.id,
                    receiverId,
                    own.card.id,
                    GrantSource.PARTICIPANT_LIST,
                    activityId,
                    now(),
                )
                given to notification(
                    kind = KIND_GIVEN,
                    from = giver,
                    text = "${giver.name}님이 명함을 줬어요",
                    pushBody = "받은 명함을 확인해 보세요",
                    activityId = activityId,
                    receivedCardId = given,
                    givenCardId = cardGrantRepository.findByPair(receiverId, user.id)?.id,
                )
            } else {
                cardId?.let { cardGrantService.switch(user, current.id, it) }
                current.id to null
            }
        }!!
        notification?.let { notificationService.notify(receiverId, it) }
        return grantId
    }

    // 찍기의 트랜잭션 부분. 받은 명함과, 커밋 뒤 코드를 만든 사람에게 남길 알림을 돌려준다
    private fun receive(user: User, code: String): Handed {
        val redeemer = profileService.profileOf(user.id)
        val now = now()
        val exchangeCode = OneTimeValues.plausible(code)
            ?.let { exchangeCodeRepository.findByHash(OneTimeValues.hash(it)) }
            ?.takeIf { it.usable(now) }
            ?: throw failed(user.id, "unknown or unusable")
        if (exchangeCode.userId == user.id) throw CardErrors.exchangeWithSelf(user.id)
        // 차단한 사이는 교환되지 않는다(계약 "차단한 상대와는 교환되지 않습니다"). 내가 건 차단은 풀어야 한다고 알리고, 상대가 건 차단은
        // 쓸 수 없는 코드와 같다(틀린 코드로 세지 않고, 코드는 쓰지 않은 채 남는다)
        if (blockService.blocks(
                user.id,
                exchangeCode.userId,
            )
        ) {
            throw blockService.blockedByMe(user.id, exchangeCode.userId)
        }
        if (blockService.blocks(exchangeCode.userId, user.id)) {
            throw CardErrors.exchangeCodeInvalid("Card exchange code rejected for user ${user.id}: blocked by issuer")
        }
        lockBoth(exchangeCode.userId, user.id) { failed(user.id, "issuer gone") }
        if (!exchangeCodeRepository.consume(exchangeCode.id, user.id, now)) throw failed(user.id, "lost the race")
        val received = cardGrantService.give(
            exchangeCode.userId,
            user.id,
            exchangeCode.cardId,
            GrantSource.QR,
            exchangeCode.activityId,
            now,
        )
        return Handed(
            received = cardGrantService.receivedOne(user, received),
            notifiedId = exchangeCode.userId,
            notification = notification(
                kind = KIND_RECEIVED,
                from = redeemer,
                text = "${redeemer.name}님이 내 명함을 받았어요",
                pushBody = "모르는 사람이면 건넨 명함을 거둘 수 있어요",
                activityId = exchangeCode.activityId,
                receivedCardId = cardGrantRepository.findByPair(user.id, exchangeCode.userId)?.id,
                givenCardId = received,
            ),
        )
    }

    // 나도 명함 주기의 트랜잭션 부분. 받은 명함과, 새로 건넸으면 커밋 뒤 상대에게 남길 알림(바꾸기만 했거나 그대로면 null)
    private fun handBack(user: User, receivedCardId: CardGrantId, cardId: CardId?): Handed {
        val giver = profileService.profileOf(user.id)
        val counterpartId = receivedBy(user.id, receivedCardId).giverId
        // 차단한 사이에는 건네지 않는다: 내가 건 차단은 풀어야 한다고 알리고, 상대가 건 차단은 상대가 없는 것과 같다
        if (blockService.blocks(user.id, counterpartId)) throw blockService.blockedByMe(user.id, counterpartId)
        if (blockService.blocks(counterpartId, user.id)) throw CardErrors.receivedNotFound(receivedCardId)
        lockBoth(counterpartId, user.id) { CardErrors.receivedNotFound(receivedCardId) }
        // 잠근 뒤 다시 읽는다: 그 사이 내가 뺐을 수 있다
        val received = receivedBy(user.id, receivedCardId)
        val current = cardGrantRepository.findByPair(user.id, counterpartId)
        val now = now()
        val handed = if (current == null || current.revoked) {
            val own =
                cardId?.let { cardService.get(user.id, it) } ?: cardService.suggested(user.id, received.activityId)
            cardGrantService.give(
                user.id,
                counterpartId,
                own.card.id,
                GrantSource.QR,
                received.activityId,
                now,
                metAt = received.metAt,
            )
        } else {
            cardId?.let { cardGrantService.switch(user, current.id, it) }
            null
        }
        return Handed(
            received = cardGrantService.receivedOne(user, receivedCardId),
            notifiedId = counterpartId,
            notification = handed?.let {
                notification(
                    kind = KIND_GIVEN,
                    from = giver,
                    text = "${giver.name}님이 명함을 줬어요",
                    pushBody = "받은 명함을 확인해 보세요",
                    activityId = received.activityId,
                    receivedCardId = it,
                    givenCardId = received.id,
                )
            },
        )
    }

    // 내가 받은 기록만 다룬다. 없는 것과 남의 것을 가르지 않는다(둘 다 404)
    private fun receivedBy(userId: UserId, cardGrantId: CardGrantId): CardGrant =
        cardGrantRepository.find(cardGrantId)?.takeIf { it.receiverId == userId }
            ?: throw CardErrors.receivedNotFound(cardGrantId)

    // 상대(to가 아닌 from)에게 남길 알림: 한 사람의 닉네임과 사진(늘 보이는 것)만 쓴다. 그 사람이 건넨 명함의 id · 이름은 싣지 않는다.
    // 종류는 둘 다 CARD_EXCHANGED이고 data.kind로 가른다. data의 두 id는 알림을 받는 사람 쪽에서 본 건넨 기록이다: receivedCardId는
    // 그 사람에게서 받은 명함(누르면 연다. 없으면 싣지 않는다), givenCardId는 그 사람에게 건넨 명함(그 자리에서 거둘 수 있다).
    // activityId는 QR을 띄운 활동이다(이 종류를 모르는 옛 앱은 그 활동 상세를 연다)
    @Suppress("LongParameterList") // 알림의 칸이다
    private fun notification(
        kind: String,
        from: Profile,
        text: String,
        pushBody: String,
        activityId: ActivityId?,
        receivedCardId: CardGrantId?,
        givenCardId: CardGrantId?,
    ) = NotificationDraft(
        type = NotificationType.CARD_EXCHANGED,
        subject = from.name,
        message = text,
        pushTitle = text,
        pushBody = pushBody,
        activityId = activityId,
        iconUrl = uploadService.publicUrl(from.imageKey),
        data = listOfNotNull(
            "kind" to kind,
            receivedCardId?.let { "receivedCardId" to it.toString() },
            givenCardId?.let { "givenCardId" to it.toString() },
            "handle" to from.handle,
        ).toMap(),
    )

    // 하루 한 번 파기: 끝난 지 하루 지난 코드(쓴 것 · 끈 것 · 지난 것 모두). 상태 보기는 가장 최근 코드만 보므로 하루면 넉넉하다
    @Transactional
    fun destroyExpired(at: OffsetDateTime) {
        val destroyed = exchangeCodeRepository.deleteExpiredBefore(at - CODE_RETENTION)
        log.info("Retention card exchange codes: destroyed {} codes", destroyed)
    }

    // 두 사람의 프로필 행을 사용자 id 순으로 잠근다. 상대의 프로필이 그 사이 없어졌으면(탈퇴) counterpartGone의 오류다
    // (찍기에서는 못 쓰는 코드, 나도 명함 주기에서는 없는 받은 명함)
    private fun lockBoth(counterpartId: UserId, userId: UserId, counterpartGone: () -> Exception) {
        listOf(counterpartId, userId).sorted().forEach {
            try {
                profileService.lockedProfileOf(it)
            } catch (e: NotFoundException) {
                if (it == userId) throw e
                throw counterpartGone()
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

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    // 건넨 결과: 응답으로 줄 받은 명함과, 커밋 뒤 notifiedId에게 남길 알림(없으면 null)
    private class Handed(val received: ReceivedCardView, val notifiedId: UserId, val notification: NotificationDraft?)

    private companion object {
        // 횟수 제한(기본값, 확인 필요): 사용자마다 10분 고정 창. 만들기는 화면이 60초마다 새로 받고 찍힐 때마다 또 받으므로 넉넉히 둔다
        val RATE_WINDOW: Duration = Duration.ofMinutes(10)
        const val ISSUE_LIMIT = 60
        const val REDEEM_LIMIT = 60
        const val FAILURE_LIMIT = 10 // 틀린 코드를 이만큼 넣으면 그 창이 끝날 때까지 교환을 막는다
        const val GIVE_BACK_LIMIT = 60 // 나도 명함 주기(거뒀다 다시 주기를 되풀이해 알림을 쏟아 내지 못하게 한다)

        // 알림 data.kind: 누가 내 QR을 찍어 내 명함을 받았다 / 상대가 나도 명함 주기로 명함을 줬다
        const val KIND_RECEIVED = "RECEIVED"
        const val KIND_GIVEN = "GIVEN"

        val CODE_RETENTION: Duration = Duration.ofDays(1)
    }
}
