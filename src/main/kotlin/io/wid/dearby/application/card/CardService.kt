package io.wid.dearby.application.card

import io.wid.dearby.application.card.required.CardGrantRepository
import io.wid.dearby.application.card.required.CardRepository
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.project.ProjectService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.card.Card
import io.wid.dearby.domain.card.CardErrors
import io.wid.dearby.domain.card.CardId
import io.wid.dearby.domain.card.CardItem
import io.wid.dearby.domain.profile.Profile
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 명함(docs/api/card.md): 내 명함 목록 · 만들기 · 하나 보기 · 고치기(보낸 칸만) · 지우기. 2026-11-16 사용자 결정(dearby-contracts
// product/05-profile.md "명함"). 지금은 주인만 본다. 건네기(QR 교환, 참가자 목록 공유)와 받은 사람에게 보이기는 다음 단계다.
// profile(담을 항목, 프로필 행 잠금)과 project(프로젝트 id)를 한 방향으로 부르고 그 둘은 card를 모른다.
// 바꾸는 규칙은 Card의 메서드에 있고 여기서는 불러오기 · 잠금, 담을 수 있는 항목 모으기, 메서드 부르기, 저장과 트랜잭션만 한다(#35).
// 명함은 프로필이 있어야 한다: 프로필이 없거나 탈퇴한 계정이면 모든 함수가 404 PROFILE_NOT_FOUND다.
// 쓰기는 모두 주인의 프로필 행을 잠그고 시작한다. 그래서 한 주인의 명함 쓰기가 차례로 처리되어 상한(5장)과 기본 명함 하나가
// 지켜지고, 그 사이 프로필 고치기가 담으려는 항목을 지우지 못한다.
// 기본 명함은 주인의 명함을 처음 읽거나(list · suggested) 쓸 때(create) 만든다. 다른 함수는 명함 id로 시작하므로 그때는 이미 기본 명함이 있다.
// 건넨 기록(card_grants, docs/api/card-exchange.md)은 여기서 두 가지만 본다: 먼저 골라 둘 명함(suggested)과, 건넨 기록이 있는 명함을
// 지울 때 그 기록을 옮기거나 거두기(delete). 건네기 · 받은 명함 · 건넨 명함은 CardExchangeService · CardGrantService가 맡는다
@Service
class CardService(
    private val cardRepository: CardRepository,
    private val cardGrantRepository: CardGrantRepository,
    private val profileService: ProfileService,
    private val projectService: ProjectService,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 내 명함: 기본 명함이 맨 앞이고 나머지는 만든 순서다. 명함이 하나도 없으면 빈 기본 명함을 만들어 돌려준다(그래서 읽기 전용
     * 트랜잭션이 아니다. 만들 때만 프로필 행을 잠그고 다시 읽어 동시에 불러도 하나만 생긴다).
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun list(userId: UserId): List<CardView> {
        val profile = profileService.profileOf(userId)
        val cards = cardRepository.findAllByUser(userId).ifEmpty {
            profileService.lockedProfileOf(userId)
            withDefault(userId)
        }
        val available = available(profile)
        return cards.map { view(it, available) }
    }

    /**
     * 명함 하나. 주인만 본다.
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), 없는 명함일 때(CARD_NOT_FOUND)
     * @throws ForbiddenException 다른 사용자의 명함일 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    @Transactional(readOnly = true)
    fun get(userId: UserId, cardId: CardId): CardView {
        val profile = profileService.profileOf(userId)
        return view(authorized(userId, cardId), available(profile))
    }

    /**
     * 건넬 때 먼저 골라 둘 명함(계약 "활동마다 마지막에 고른 명함을 기억합니다"): 그 활동에서 마지막으로 건넨 명함, 없으면 어디서든
     * 마지막으로 건넨 명함, 그것도 없으면 기본 명함. 거둔 기록과 지운 명함은 세지 않는다. activityId가 없거나 모르는 활동이면
     * 어디서든 마지막으로 건넨 명함부터 본다. 명함이 하나도 없던 주인은 list처럼 이때 기본 명함이 생긴다.
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun suggested(userId: UserId, activityId: ActivityId?): CardView {
        val cards = list(userId)
        val lastGiven = activityId?.let { cardGrantRepository.findLastGivenCardId(userId, it) }
            ?: cardGrantRepository.findLastGivenCardId(userId, null)
        return cards.firstOrNull { it.card.id == lastGiven } ?: cards.first { it.card.isDefault }
    }

    /**
     * 만들어 내 명함 맨 뒤에 둔다(Card.create). default가 true면 새 명함이 기본 명함이 되고 그때까지의 기본 명함은 기본이 아니게 된다.
     * 형식 오류(400)를 모두 본 뒤 상한(409)을 본다. 상한은 처음에 서버가 만든 기본 명함도 센다.
     * 저장한 뒤 다시 읽어 돌려준다(시각이 보기 · 목록과 같은 모양으로 나간다).
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND)
     * @throws InvalidInputException 이름이 비었거나 규칙에 맞지 않을 때, 같은 항목이 두 번 들었을 때(CARD_ITEM_DUPLICATED),
     * 프로필에 없는 항목일 때(CARD_ITEM_NOT_IN_PROFILE)
     * @throws ConflictException 명함이 이미 상한만큼 있을 때(CARD_LIMIT_REACHED)
     */
    @Throws(NotFoundException::class, InvalidInputException::class, ConflictException::class)
    @Transactional
    fun create(userId: UserId, cardInput: CardInput): CardView {
        val available = available(profileService.lockedProfileOf(userId))
        val card = Card.create(
            id = UUID.randomUUID(),
            userId = userId,
            name = cardInput.name,
            items = cardInput.items.orEmpty(),
            available = available,
            isDefault = cardInput.default == true,
            createdAt = now(),
        )
        if (withDefault(userId).size >= Card.MAX_COUNT_PER_USER) throw CardErrors.limitReached(userId)
        cardRepository.create(card)
        return view(checkNotNull(cardRepository.find(card.id)) { "Created card missing: ${card.id}" }, available)
    }

    /**
     * 보낸 칸만 바꾼다(Card.edit · changeDefault). 항목은 보내면 통째로 바뀌고, 보내지 않으면 저장된 그대로다.
     * default가 true면 이 명함이 기본 명함이 되고 그때까지의 기본 명함은 같은 트랜잭션에서 기본이 아니게 된다. 바뀐 것이 없으면 쓰지 않는다.
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), 없는 명함일 때(CARD_NOT_FOUND)
     * @throws ForbiddenException 다른 사용자의 명함일 때
     * @throws InvalidInputException 만들기와 같다
     * @throws ConflictException 기본 명함의 기본을 끄려 할 때(DEFAULT_CARD_REQUIRED)
     */
    @Throws(
        NotFoundException::class,
        ForbiddenException::class,
        InvalidInputException::class,
        ConflictException::class,
    )
    @Transactional
    fun patch(userId: UserId, cardId: CardId, cardInput: CardInput): CardView {
        val available = available(profileService.lockedProfileOf(userId))
        val current = authorized(userId, cardId)
        val card = current.edit(cardInput.name, cardInput.items, available).changeDefault(cardInput.default)
        if (card != current) cardRepository.update(card, now())
        return view(card, available)
    }

    /**
     * 지운다. 명함은 항목을 가리키는 표시일 뿐이라 바로 지운다(되살리는 경로는 없다). 아직 쓰지 않은 교환 코드도 함께 지워진다(FK).
     * 이 명함을 건넨 기록이 있으면 받은 사람들에게 무엇을 보일지 함께 정해야 한다(계약 "건넨 뒤에 바꾸기"): moveTo(내 다른 명함)로
     * 옮기거나 revoke로 거둔다. 건넨 기록이 없으면 둘 다 없어도 된다(보낸 moveTo는 그래도 내 다른 명함이어야 한다).
     * 옮기기 · 거두기와 지우기는 한 트랜잭션이고 받은 사람에게 알리지 않는다.
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), 없는 명함일 때(CARD_NOT_FOUND, moveTo 포함)
     * @throws ForbiddenException 다른 사용자의 명함일 때(moveTo 포함)
     * @throws InvalidInputException moveTo가 지우는 명함 자신일 때, moveTo와 revoke를 함께 보냈을 때
     * @throws ConflictException 기본 명함일 때(DEFAULT_CARD_REQUIRED), 건넨 기록이 있는데 moveTo도 revoke도 없을 때(CARD_IN_USE)
     */
    @Throws(
        NotFoundException::class,
        ForbiddenException::class,
        InvalidInputException::class,
        ConflictException::class,
    )
    @Transactional
    fun delete(userId: UserId, cardId: CardId, moveTo: CardId?, revoke: Boolean) {
        profileService.lockedProfileOf(userId)
        authorized(userId, cardId).requireDeletable()
        if (moveTo != null) {
            if (moveTo == cardId || revoke) throw CardErrors.deleteDecisionInvalid(cardId)
            authorized(userId, moveTo)
        }
        val grants = cardGrantRepository.countByCard(cardId)
        if (grants > 0) {
            if (moveTo == null && !revoke) throw CardErrors.inUse(cardId, grants)
            cardGrantRepository.moveCard(cardId, moveTo, now())
        }
        cardRepository.delete(cardId)
    }

    // 하루 한 번 파기(#22, docs/api/auth.md "보관과 파기"): 탈퇴한 지 30일 지난 계정의 명함(담은 항목 포함).
    // 프로필 행은 핸들을 쥔 채 2년 남아 FK cascade로는 그때까지 지워지지 않으므로 여기서 지운다
    @Transactional
    fun destroyWithdrawn(at: OffsetDateTime) {
        val destroyed = cardRepository.destroyWithdrawnBefore(at - Retention.WITHDRAWN_CONTENT)
        log.info("Retention cards: destroyed {} cards", destroyed)
    }

    // 그 주인의 명함. 하나도 없으면 빈 기본 명함을 만들고 다시 읽는다. 프로필 행을 잠근 뒤에 부른다
    private fun withDefault(userId: UserId): List<Card> = cardRepository.findAllByUser(userId).ifEmpty {
        cardRepository.create(Card.emptyDefault(UUID.randomUUID(), userId, now()))
        cardRepository.findAllByUser(userId)
    }

    // 명함 하나를 누가 다룰 수 있는지는 여기서만 정한다. 지금은 보기 · 고치기 · 지우기 모두 주인만 된다. 없는 명함은 404, 아니면 403
    // (프로젝트와 같다). 받은 사람에게 보이기를 붙일 때도 명함 자체는 주인만 다룬다(받은 사람은 명함이 아니라 항목을 본다)
    private fun authorized(userId: UserId, cardId: CardId): Card {
        val card = cardRepository.find(cardId) ?: throw CardErrors.notFound(cardId)
        if (card.userId != userId) throw CardErrors.notOwned(cardId, userId)
        return card
    }

    // 지금 명함에 담을 수 있는 항목: 프로필의 항목(CardItem.of)과 지우지 않은 내 프로젝트(목록 순서). 응답의 항목 순서이기도 하다
    private fun available(profile: Profile): List<CardItem> =
        CardItem.of(profile) + projectService.list(profile.userId).map { CardItem.project(it.id) }

    private fun view(card: Card, available: List<CardItem>) = CardView(card, card.shown(available))

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)
}
