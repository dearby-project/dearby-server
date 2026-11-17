package io.wid.dearby.application.card

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.block.BlockService
import io.wid.dearby.application.card.required.CardGrantRepository
import io.wid.dearby.application.card.required.CardRepository
import io.wid.dearby.application.participation.ActivityRecordView
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.participation.ParticipationView
import io.wid.dearby.application.participation.PersonalRecordView
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.profile.PublicProfileView
import io.wid.dearby.application.project.ProjectService
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.card.CardErrors
import io.wid.dearby.domain.card.CardGrant
import io.wid.dearby.domain.card.CardGrantId
import io.wid.dearby.domain.card.CardId
import io.wid.dearby.domain.card.GrantSource
import io.wid.dearby.domain.card.sharedWith
import io.wid.dearby.domain.participation.Completion
import io.wid.dearby.domain.participation.CompletionSource
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.user.User
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Optional
import java.util.UUID

// 건넨 기록(docs/api/card-exchange.md): 받은 명함(연락처함) 보기 · 메모와 만난 활동 고치기 · 빼기, 건넨 명함 보기 · 다른 명함으로
// 바꾸기 · 거두기, 명함을 받은 사람에게 보이는 프로필. 2026-11-16 사용자 결정(dearby-contracts product/05-profile.md).
// profile · project · participation · activity를 한 방향으로 부르고 그쪽은 card를 모른다.
// 받은 사람에게 보이는 것은 사본이 아니다: 볼 때마다 건넨 사람의 지금 프로필과 지금 그 명함에 담긴 항목으로 만든다(SharedProfile).
// 캐시하지 않으므로 프로필이나 명함의 항목을 고치면, 건넨 명함을 바꾸거나 거두면 다음 조회부터 바로 반영된다.
// 받은 사람에게는 명함 id · 이름 · 장수와 받지 못한 항목의 표시를 주지 않는다. 건넨 사람에게는 받은 사람의 메모 · 만난 활동을 주지 않는다.
// 받은 명함에는 반대 방향도 함께 준다(2026-11-16 사용자 결정 "나도 명함 주기"): 내가 그 사람에게 지금 건넨 내 명함(MyGivenCard).
// 건네는 것 자체는 CardExchangeService.giveBack이 한다.
// 바꾸기 · 거두기는 조용하다: 알림을 남기지 않는다.
// 탈퇴했거나 프로필이 없는 상대의 기록은 목록에서 빠지고 하나 보기는 404다(참가자 목록이 탈퇴한 사람을 빼는 것과 같다).
// 쓰기는 건넨 기록 행을 잠그고(select for update) 읽어 받은 사람의 고치기와 건넨 사람의 바꾸기가 서로 덮지 않는다. 건넨 사람의
// 쓰기는 그 앞에 프로필 행을 잠가 명함 지우기 · 고치기와 차례를 정한다(프로필 → 건넨 기록 순서)
@Service
@Suppress("TooManyFunctions") // 받은 쪽 · 건넨 쪽 · 건네기 · 파기의 일마다 하나다
class CardGrantService(
    private val cardGrantRepository: CardGrantRepository,
    private val cardRepository: CardRepository,
    private val profileService: ProfileService,
    private val projectService: ProjectService,
    private val participationService: ParticipationService,
    private val activityService: ActivityService,
    private val blockService: BlockService,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 내가 받은 명함(연락처함): 최근에 만난 순. metActivityId를 주면 그 활동에서 만난 것만. 목록은 가벼운 모양이라 활동 기록과
     * 프로젝트를 읽지 않는다(하나 보기에서 준다).
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun received(user: User, metActivityId: ActivityId?): List<ReceivedCardView> {
        profileService.profileOf(user.id)
        val grants = cardGrantRepository.findAllReceived(user.id, metActivityId)
        val activities = activityService.findOpenTo(grants.mapNotNull { it.metActivityId }, user)
        val given = cardGrantRepository.findAllGiven(user.id).associateBy { it.receiverId }
        val names = cardRepository.findAllByUser(user.id).associate { it.id to it.name }
        return grants.mapNotNull { grant ->
            profileService.findProfile(grant.giverId)?.let {
                ReceivedCardView(
                    grant,
                    shared(it, grant, user, detail = false),
                    grant.metActivityId?.let(activities::get),
                    given[grant.giverId]?.let { mine -> myGivenCard(mine, names::get) },
                )
            }
        }
    }

    /**
     * 내가 받은 명함 하나: 건넨 사람의 지금 프로필에서 공개 항목과 건넨 명함의 항목을 모은 모습.
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), 내가 받은 기록이 아니거나 건넨 사람이 탈퇴했을 때
     * (RECEIVED_CARD_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun receivedOne(user: User, cardGrantId: CardGrantId): ReceivedCardView {
        profileService.profileOf(user.id)
        return receivedView(user, receivedBy(user.id, cardGrantRepository.find(cardGrantId), cardGrantId))
    }

    /**
     * 받은 명함의 메모 · 만난 활동을 고친다(CardGrant.annotate, 받은 사람만). 만난 활동은 내가 참가한 활동
     * (ParticipationService.isParticipant: 프로필 활동 섹션에 나오는 활동)만 붙일 수 있고 언제든 바꾸거나 뗄 수 있다.
     * @throws NotFoundException receivedOne과 같다
     * @throws InvalidInputException 메모가 규칙에 맞지 않을 때, 내가 참가한 활동이 아닐 때(MET_ACTIVITY_NOT_PARTICIPATED)
     */
    @Throws(NotFoundException::class, InvalidInputException::class)
    @Transactional
    fun annotate(
        user: User,
        cardGrantId: CardGrantId,
        memo: String?,
        metActivityId: Optional<ActivityId>?,
    ): ReceivedCardView {
        profileService.profileOf(user.id)
        val current = receivedBy(user.id, cardGrantRepository.findForUpdate(cardGrantId), cardGrantId)
        val attached = metActivityId?.orElse(null)
        if (attached != null && attached != current.metActivityId &&
            !participationService.isParticipant(user.id, attached)
        ) {
            throw CardErrors.metActivityNotParticipated(user.id)
        }
        val cardGrant = current.annotate(memo, metActivityId)
        if (cardGrant != current) cardGrantRepository.update(cardGrant, now())
        return receivedView(user, cardGrant)
    }

    /**
     * 받은 명함을 내 연락처함에서 뺀다: 건넨 기록을 지운다(메모도 사라진다). 그 뒤 나에게는 그 사람의 공개 프로필만 보이고, 건넨
     * 사람의 건넨 명함 목록에서도 빠진다. 내가 그 사람에게 건넨 명함(반대 방향)은 그대로다.
     * @throws NotFoundException receivedOne과 같다(건넨 사람이 탈퇴했어도 뺄 수 있다)
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun removeReceived(user: User, cardGrantId: CardGrantId) {
        profileService.profileOf(user.id)
        receivedBy(user.id, cardGrantRepository.findForUpdate(cardGrantId), cardGrantId)
        cardGrantRepository.delete(cardGrantId)
    }

    /**
     * 내가 건넨 명함: 최근에 건넨 순. 거둔 기록도 남아 있다(cardId가 null).
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun given(user: User): List<GivenCardView> {
        profileService.profileOf(user.id)
        val grants = cardGrantRepository.findAllGiven(user.id)
        val activities = activityService.findOpenTo(grants.mapNotNull { it.activityId }, user)
        return grants.mapNotNull { grant ->
            val activity = grant.activityId?.let(activities::get)
            if (grant.receiverId == null) {
                GivenCardView(grant, null, activity)
            } else {
                profileService.findProfile(grant.receiverId)?.let { GivenCardView(grant, it, activity) }
            }
        }
    }

    /**
     * 그 사람에게 건넨 명함을 내 다른 명함으로 바꾼다(거뒀던 기록이면 다시 건넨다). 받은 사람에게 알리지 않는다.
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), 내가 건넨 기록이 아니거나 받은 사람이 탈퇴했을 때
     * (GIVEN_CARD_NOT_FOUND), 없는 명함일 때(CARD_NOT_FOUND)
     * @throws ForbiddenException 다른 사용자의 명함일 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    @Transactional
    fun switch(user: User, cardGrantId: CardGrantId, cardId: CardId): GivenCardView {
        profileService.lockedProfileOf(user.id)
        val current = givenBy(user.id, cardGrantRepository.findForUpdate(cardGrantId), cardGrantId)
        val card = cardRepository.find(cardId) ?: throw CardErrors.notFound(cardId)
        if (card.userId != user.id) throw CardErrors.notOwned(cardId, user.id)
        val cardGrant = current.switchedTo(cardId)
        if (cardGrant != current) cardGrantRepository.update(cardGrant, now())
        return givenView(user, cardGrant)
    }

    /**
     * 그 사람에게 건넨 명함을 거둔다. 기록은 남아 받은 사람의 연락처함에 만난 곳 · 메모와 함께 있고 공개 프로필만 보인다.
     * 이미 거둔 기록이면 그대로 끝낸다. 받은 사람에게 알리지 않는다.
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND), 내가 건넨 기록이 아닐 때(GIVEN_CARD_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun revoke(user: User, cardGrantId: CardGrantId) {
        profileService.lockedProfileOf(user.id)
        val current = givenBy(user.id, cardGrantRepository.findForUpdate(cardGrantId), cardGrantId)
        if (!current.revoked) cardGrantRepository.update(current.revoke(), now())
    }

    /**
     * 그 핸들의 프로필 주인이 viewer에게 건넨(거두지 않은) 명함이 있으면 viewer에게 보이는 프로필, 없으면 null(공개 프로필을 준다).
     * @throws NotFoundException 그 핸들의 프로필이 없을 때(PROFILE_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun sharedProfile(viewer: User, handle: String): SharedProfileView? {
        val giver = profileService.findByHandle(handle)
        val cardGrant =
            cardGrantRepository.findByPair(giver.userId, viewer.id)?.takeUnless { it.revoked } ?: return null
        if (blockService.blocks(giver.userId, viewer.id)) return null
        return shared(giver, cardGrant, viewer, detail = true)
    }

    // 건넨다(QR 찍기와 "나도 명함 주기"가 부른다, 두 사람의 프로필 행을 잠근 트랜잭션 안에서): 그 방향의 기록이 없으면 만들고
    // 있으면 같은 기록을 고친다(CardGrant.givenAgain: 명함 · 건넨 길 · 활동 · 시각을 바꾸고 받은 사람의 기록은 남긴다).
    // metAt은 새 기록의 만난 시각이다(기본은 지금. 돌려 건넬 때는 먼저 받은 기록의 만난 시각). 건넨 기록의 id
    @Suppress("LongParameterList") // 건넨 기록의 칸이다
    @Transactional
    fun give(
        giverId: UserId,
        receiverId: UserId,
        cardId: CardId,
        source: GrantSource,
        activityId: ActivityId?,
        at: OffsetDateTime,
        metAt: OffsetDateTime = at,
    ): CardGrantId {
        val current = cardGrantRepository.findByPairForUpdate(giverId, receiverId)
        if (current == null) {
            val cardGrant =
                CardGrant.given(UUID.randomUUID(), giverId, receiverId, cardId, source, activityId, at, metAt)
            cardGrantRepository.create(cardGrant, at)
            return cardGrant.id
        }
        cardGrantRepository.update(current.givenAgain(cardId, source, activityId, at), at)
        return current.id
    }

    // 두 사람 사이의 지금 건넨 기록(giverId → receiverId). 없으면 null. 참가자 목록이 줄마다 "건넨 명함 · 받은 명함"을 붙일 때 쓴다
    @Transactional(readOnly = true)
    fun between(giverId: UserId, receiverId: UserId): CardGrant? = cardGrantRepository.findByPair(giverId, receiverId)

    // viewer에게 보이는 그 회원의 연락처(팀 화면의 팀원 연락처, docs/api/team.md "팀원의 연락처"): 공개로 켠 연락처와 그 회원이 viewer에게
    // 건넨(거두지 않은) 명함에 담은 연락처. 받은 명함 · 프로필 페이지에 보이는 것과 같고 더 넓히지 않는다. 그 회원이 viewer를 차단했으면
    // 공개 연락처만이다. receivedCardId는 viewer가 받은 명함(거뒀거나 차단이면 null). 그 회원이 탈퇴했으면 null
    @Transactional(readOnly = true)
    fun contactsSeenBy(ownerId: UserId, viewerId: UserId): SeenContacts? {
        val owner = profileService.findProfile(ownerId) ?: return null
        val grant = cardGrantRepository.findByPair(ownerId, viewerId)
            ?.takeUnless { it.revoked || blockService.blocks(ownerId, viewerId) }
        val granted = grant?.cardId?.let(cardRepository::find)?.items.orEmpty()
        return SeenContacts(owner.sharedWith(granted).profile.contacts, grant?.id)
    }

    // giver가 receiver에게 지금 건넨 명함(기록 · 명함 id · 명함 이름). 거뒀으면 null. 참가자 목록 한 줄의 건넨 명함 이름에 쓴다
    @Transactional(readOnly = true)
    fun givenTo(giverId: UserId, receiverId: UserId): MyGivenCard? =
        cardGrantRepository.findByPair(giverId, receiverId)?.let { mine ->
            myGivenCard(mine) { cardRepository.find(it)?.name }
        }

    // 게스트 세션이 받은 기록 하나를 게스트에게 보이는 모습으로(GuestCardService가 부른다). 회원의 받은 명함과 같은 규칙이고 보는
    // 사람이 로그인하지 않은 사람이다: 활동은 누구에게나 열리는 것만 든다. 메모와 내가 건넨 명함은 없다. 건넨 사람이 탈퇴했으면 null
    @Transactional(readOnly = true)
    fun guestView(cardGrant: CardGrant, detail: Boolean): ReceivedCardView? {
        val giver = profileService.findProfile(cardGrant.giverId) ?: return null
        val metActivity = cardGrant.metActivityId?.let { activityService.findOpenTo(listOf(it), null)[it] }
        return ReceivedCardView(cardGrant, shared(giver, cardGrant, null, detail), metActivity)
    }

    // 하루 한 번 파기(#22, docs/api/auth.md "보관과 파기"): 탈퇴한 지 30일 지난 계정이 건넸거나 받은 기록(받은 사람의 메모 포함).
    // 프로필 행은 핸들을 쥔 채 2년 남아 FK cascade로는 그때까지 지워지지 않으므로 여기서 지운다
    @Transactional
    fun destroyWithdrawn(at: OffsetDateTime) {
        val destroyed = cardGrantRepository.destroyWithdrawnBefore(at - Retention.WITHDRAWN_CONTENT)
        log.info("Retention card grants: destroyed {} grants", destroyed)
    }

    // 내가 받은 기록만 다룬다. 없는 것과 남의 것을 가르지 않는다(둘 다 404)
    private fun receivedBy(userId: UserId, cardGrant: CardGrant?, cardGrantId: CardGrantId): CardGrant =
        cardGrant?.takeIf { it.receiverId == userId } ?: throw CardErrors.receivedNotFound(cardGrantId)

    private fun givenBy(userId: UserId, cardGrant: CardGrant?, cardGrantId: CardGrantId): CardGrant =
        cardGrant?.takeIf { it.giverId == userId } ?: throw CardErrors.givenNotFound(cardGrantId)

    private fun receivedView(user: User, cardGrant: CardGrant): ReceivedCardView {
        val giver = profileService.findProfile(cardGrant.giverId) ?: throw CardErrors.receivedNotFound(cardGrant.id)
        val metActivity = cardGrant.metActivityId?.let { activityService.findOpenTo(listOf(it), user)[it] }
        val given = cardGrantRepository.findByPair(user.id, cardGrant.giverId)
            ?.let { mine -> myGivenCard(mine) { cardRepository.find(it)?.name } }
        return ReceivedCardView(cardGrant, shared(giver, cardGrant, user, detail = true), metActivity, given)
    }

    // 내가 그 사람에게 지금 건넨 명함. 거뒀으면(또는 그 명함이 없어졌으면) null이다
    private fun myGivenCard(mine: CardGrant, nameOf: (CardId) -> String?): MyGivenCard? =
        mine.cardId?.let { cardId -> nameOf(cardId)?.let { MyGivenCard(mine, cardId, it) } }

    private fun givenView(user: User, cardGrant: CardGrant): GivenCardView {
        val receiver = cardGrant.receiverId?.let {
            profileService.findProfile(it) ?: throw CardErrors.givenNotFound(cardGrant.id)
        }
        return GivenCardView(
            cardGrant,
            receiver,
            cardGrant.activityId?.let {
                activityService.findOpenTo(listOf(it), user)[it]
            },
        )
    }

    // 건넨 사람의 지금 프로필과 지금 그 명함에 담긴 항목으로 viewer에게 보이는 모습을 만든다. 거둔 기록이면 공개 항목만 남는다.
    // 활동 기록은 viewer에게 열리는 활동만, 프로젝트는 지우지 않은 것만 든다. detail이 아니면(목록) 활동 기록과 프로젝트를 읽지 않는다
    // 건넨 사람이 viewer를 차단했으면 거둔 것처럼 공개 항목만 남는다(계약 "차단한 상대에게는 내 카드가 보이지 않습니다". 기록은 그대로라 풀면 돌아온다)
    private fun shared(giver: Profile, cardGrant: CardGrant, viewer: User?, detail: Boolean): SharedProfileView {
        val hidden = viewer != null && blockService.blocks(giver.userId, viewer.id)
        val granted = cardGrant.cardId?.takeUnless { hidden }?.let(cardRepository::find)?.items.orEmpty()
        val shared = giver.sharedWith(granted)
        val activities = participationService.takeIf {
            detail &&
                (shared.participatingActivities || shared.pastActivities)
        }
            ?.sharedProfileActivities(giver.userId, viewer)
        return SharedProfileView(
            profile = PublicProfileView(
                shared.profile,
                profileService.jobsOf(shared.profile.currentJobs, shared.profile.desiredJobs),
            ),
            realName = shared.realName,
            participatingActivities = activities?.participating.orEmpty()
                .takeIf { shared.participatingActivities }.orEmpty().map(::sharedActivity),
            pastActivities = activities?.past.orEmpty().takeIf {
                shared.pastActivities
            }.orEmpty().map(::sharedActivity),
            projects = if (detail && shared.projectIds.isNotEmpty()) {
                projectService.list(giver.userId).filter { it.id in shared.projectIds }
            } else {
                emptyList()
            },
        )
    }

    // 신청(앱 참여, 주최 측이 승인)이 아닌 기록은 본인이 남긴 것이다(계약 "본인이 기록함"). 수료는 참가자의 수료 표시만 싣는다
    // (내 활동의 completion과 같은 판정)
    // 개인 기록(지난 활동 추가)은 본인 기록이고 수료는 적은 대로다
    private fun sharedActivity(record: ActivityRecordView) = when (record) {
        is ParticipationView -> SharedActivity(
            record.activity,
            record.participation.application == null,
            record.participation.completion?.takeIf { record.state.participant },
        )

        is PersonalRecordView -> SharedActivity(
            null,
            true,
            Completion(record.request.createdAt, CompletionSource.SELF, record.request.userId)
                .takeIf { record.request.completed },
            record,
        )
    }

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)
}
