package io.wid.dearby.application.contactshare

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.block.BlockService
import io.wid.dearby.application.card.CardExchangeService
import io.wid.dearby.application.card.CardGrantService
import io.wid.dearby.application.contactshare.required.ContactShareRepository
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.profile.PublicProfileView
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.JoinMode
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.card.CardGrantId
import io.wid.dearby.domain.card.CardId
import io.wid.dearby.domain.contactshare.ContactList
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

// 참가자 목록에서 공유(docs/api/contact-share.md, 계약 02 "참가자 목록에서 공유"): 호스트가 켠 활동에서 확정된 참가자가 목록에 자기를
// 보이게 켜고(기본 꺼짐), 목록에 보이는 사람끼리 서로를 보고 명함을 건넨다(서로 켠 사람끼리만, [미정 D-7] 기본안).
// activity · participation · card · profile · authority를 한 방향으로 부르고 그쪽은 contactshare를 모른다. 건네기는 명함 건네기의
// 같은 기록(card_grants, source PARTICIPANT_LIST)을 쓴다(CardExchangeService.giveInActivity)
@Service
@Suppress("LongParameterList") // 부르는 도메인마다 하나다
class ContactShareService(
    private val contactShareRepository: ContactShareRepository,
    private val activityService: ActivityService,
    private val participationService: ParticipationService,
    private val profileService: ProfileService,
    private val cardGrantService: CardGrantService,
    private val cardExchangeService: CardExchangeService,
    private val authorityService: AuthorityService,
    private val uploadService: UploadService,
    private val blockService: BlockService,
) {

    /**
     * 그 활동의 연락처 공유(호스트가 켰는지)와 목록을 닫는 날. 활동을 볼 수 있으면 누구나 본다.
     * @throws NotFoundException 없는 활동이거나 열리지 않을 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun settings(activityId: ActivityId, viewer: User?): ContactShareSettings {
        val activity = activityService.get(activityId, viewer).activity
        return ContactShareSettings(contactShareRepository.isEnabled(activityId), ContactList.closesOn(activity))
    }

    /**
     * 호스트가 연락처 공유를 켜거나 끈다. 운영자이거나 activity.edit이 있어야 한다. 끄면 목록이 닫히지만 켠 사람의 기록은 남는다(다시 켜면 그대로).
     * @throws NotFoundException 없는 활동
     * @throws ForbiddenException activity.edit이 없을 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    @Transactional
    fun setEnabled(user: User, activityId: ActivityId, enabled: Boolean): ContactShareSettings {
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(activityId))
        val activity = activityService.lockForRecord(activityId)
        contactShareRepository.saveEnabled(activityId, enabled, user.id, now())
        return ContactShareSettings(enabled, ContactList.closesOn(activity))
    }

    /**
     * 그 활동에서 내 공유 상태: 호스트가 켰는지, 내가 확정된 참가자인지, 목록에 나를 보이게 켰는지, 목록이 닫혔는지.
     * @throws NotFoundException 없는 활동이거나 열리지 않을 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun mine(user: User, activityId: ActivityId): MyContactShare {
        val activity = activityService.get(activityId, user).activity
        return MyContactShare(
            enabled = contactShareRepository.isEnabled(activityId),
            participant = participationService.isParticipant(user.id, activityId),
            shown = contactShareRepository.isShown(user.id, activityId),
            closesOn = ContactList.closesOn(activity),
            closed = ContactList.closed(activity, today()),
            asked = contactShareRepository.isAsked(user.id, activityId),
        )
    }

    /**
     * "처음 들어가면 묻기"를 물었다고 남긴다(계정에 남아 기기를 바꿔도 다시 묻지 않는다). 이미 남겼으면 그대로다. 켜기 · 끄기도 함께 남긴다.
     * 참가 기록(내 활동에 담음)이 있어야 한다. 호스트가 켰는지 · 목록이 닫혔는지는 보지 않는다.
     * @throws NotFoundException 없는 활동이거나 열리지 않을 때, 그 활동의 참가 기록이 없을 때(MY_ACTIVITY_NOT_FOUND, 내 활동의 한 건 조회와 같다)
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun markAsked(user: User, activityId: ActivityId): MyContactShare {
        activityService.get(activityId, user)
        if (!contactShareRepository.markAsked(user.id, activityId, now())) {
            throw NotFoundException("담은 활동이 아닙니다", "My activity not found: $activityId", "MY_ACTIVITY_NOT_FOUND")
        }
        return mine(user, activityId)
    }

    /**
     * 목록에 나를 보이게 켠다(shown true)거나 끈다(false). 끄면 그 즉시 목록에서 사라진다(이미 받아 간 명함은 그대로다).
     * 켜기는 호스트가 켰고, 목록이 닫히지 않았고, 확정된 참가자일 때만이다. 끄기는 언제나 된다.
     * @throws NotFoundException 없는 활동이거나 열리지 않을 때
     * @throws ConflictException 호스트가 켜지 않음(CONTACT_SHARE_DISABLED), 목록이 닫힘(CONTACT_LIST_CLOSED), 확정된 참가자가 아님(NOT_PARTICIPANT)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun setShown(user: User, activityId: ActivityId, shown: Boolean): MyContactShare {
        activityService.get(activityId, user)
        if (shown) {
            val activity = activityService.lockForRecord(activityId)
            requireOpen(activity)
            if (!participationService.isParticipant(user.id, activityId) ||
                !contactShareRepository.show(user.id, activityId, now())
            ) {
                throw notParticipant(user.id, activityId)
            }
        } else {
            contactShareRepository.hide(user.id, activityId)
        }
        // 켜기 · 끄기는 물음에 답한 것이기도 하다. 참가 기록이 없으면(끄기) 남기지 않는다
        contactShareRepository.markAsked(user.id, activityId, now())
        return mine(user, activityId)
    }

    /**
     * 참가자 목록: 목록에 나를 보이게 켠 확정된 참가자(나는 빼고, 켠 순). 나도 켜야 본다. 호스트(운영자, participant.view)는 켜지 않아도 본다.
     * @throws NotFoundException 없는 활동이거나 열리지 않을 때
     * @throws ConflictException 호스트가 켜지 않음(CONTACT_SHARE_DISABLED), 목록이 닫힘(CONTACT_LIST_CLOSED), 내가 켜지 않음(CONTACT_SHARE_OFF)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(user: User, activityId: ActivityId): List<ContactListEntry> {
        val activity = activityService.get(activityId, user).activity
        requireOpen(activity)
        val host = authorityService.allows(user, Permission.PARTICIPANT_VIEW, Scope.activity(activityId))
        if (!host && !visible(user.id, activityId)) throw shareOff(user.id, activityId)
        val selfRecorded = activity.joining.mode == JoinMode.EXTERNAL
        // 차단한 사이(어느 쪽이든)와 나를 신고한 사람은 서로의 목록에 보이지 않는다(계약 "신고 · 차단한 상대에게는 내 카드가 보이지 않습니다")
        val others = members(activityId).filter { it != user.id }
        val hidden = blockService.hiddenFrom(user.id, others)
        return others.filter { it !in hidden }.mapNotNull { entry(user.id, it, selfRecorded) }
    }

    /**
     * 목록에서 상대(handle)에게 내 명함을 건넨다. 나와 상대 모두 목록에 보여야 한다. cardId가 없으면 먼저 골라 둘 명함(이 활동에서 마지막으로
     * 건넨 명함 → 마지막으로 건넨 명함 → 기본 명함)이다. 받은 사람의 만난 활동은 이 활동이다(처음 받을 때).
     * @return 그 상대의 목록 한 줄
     * @throws NotFoundException 없는 활동, 목록에 없는 상대(CONTACT_NOT_IN_LIST), 없는 명함(CARD_NOT_FOUND), 프로필이 없음(PROFILE_NOT_FOUND)
     * @throws ConflictException 호스트가 켜지 않음, 목록이 닫힘, 내가 켜지 않음(CONTACT_SHARE_OFF)
     * @throws ForbiddenException 다른 사용자의 명함
     * @throws TooManyRequestsException 너무 자주 건넸을 때
     */
    @Throws(
        NotFoundException::class,
        ConflictException::class,
        ForbiddenException::class,
        TooManyRequestsException::class,
    )
    fun give(user: User, activityId: ActivityId, handle: String, cardId: CardId?): ContactListEntry {
        val activity = activityService.get(activityId, user).activity
        val receiverId = userIdOf(handle)?.takeIf { it != user.id } ?: throw notInList(handle)
        cardExchangeService.giveInActivity(user, receiverId, cardId, activityId, { notInList(handle) }) {
            requireOpen(activityService.lockForRecord(activityId))
            if (!visible(user.id, activityId)) throw shareOff(user.id, activityId)
            if (!visible(receiverId, activityId)) throw notInList(handle)
            if (receiverId in blockService.hiddenFrom(user.id, listOf(receiverId))) throw notInList(handle)
        }
        return entry(user.id, receiverId, activity.joining.mode == JoinMode.EXTERNAL) ?: throw notInList(handle)
    }

    // 두 사람이 같은 활동의 참가자 목록에서 서로 보이는지(팀 초대의 "같은 활동의 참가자 목록에서 서로 공유 중인 회원", docs/api/team.md):
    // 호스트가 켰고 닫히지 않은 활동에서 둘 다 켰고 둘 다 확정된 참가자다. 차단 · 신고로 서로 숨긴 사이는 아니다
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun sharingTogether(a: UserId, b: UserId): Boolean {
        if (b in blockService.hiddenFrom(a, listOf(b)) || a in blockService.hiddenFrom(b, listOf(a))) return false
        val activities = contactShareRepository.findSharedTogether(a, b)
        if (activities.isEmpty()) return false
        val open = activityService.findOpenTo(activities, null).values.map { it.activity }
        return open.any { activity ->
            contactShareRepository.isEnabled(activity.id) && !ContactList.closed(activity, today()) &&
                participationService.isParticipant(a, activity.id) && participationService.isParticipant(b, activity.id)
        }
    }

    @Suppress("SwallowedException") // 없는 핸들은 목록에 없는 사람과 같은 404다
    private fun userIdOf(handle: String): UserId? = try {
        profileService.findByHandle(handle).userId
    } catch (e: NotFoundException) {
        null
    }

    // 목록에 보이는지: 켰고 지금 확정된 참가자다(거절 · 탈락으로 참가자가 아니게 되면 켠 기록이 남아도 빠진다)
    private fun visible(userId: UserId, activityId: ActivityId): Boolean =
        contactShareRepository.isShown(userId, activityId) && participationService.isParticipant(userId, activityId)

    private fun members(activityId: ActivityId): List<UserId> =
        contactShareRepository.findShown(activityId).filter { participationService.isParticipant(it, activityId) }

    // 목록 한 줄: 늘 보이는 것(핸들 · 닉네임 · 사진), 공개 프로필의 직업 · 소개(Profile.publicView, 공개로 켠 것만)와 나와 그 사람
    // 사이의 건넨 기록(내가 건넨 명함의 이름 포함). 명함으로 건넨 항목은 싣지 않는다(계약 "누가 어떤 명함을 냈는지는 나오지 않습니다").
    // 탈퇴했으면 null
    private fun entry(viewerId: UserId, memberId: UserId, selfRecorded: Boolean): ContactListEntry? {
        val profile = profileService.findProfile(memberId) ?: return null
        val publicProfile = profile.publicView()
        val given = cardGrantService.givenTo(viewerId, memberId)
        val received = cardGrantService.between(memberId, viewerId)
        return ContactListEntry(
            handle = profile.handle,
            name = profile.name,
            imageUrl = uploadService.publicUrl(profile.imageKey),
            selfRecorded = selfRecorded,
            givenCardId = given?.grant?.id,
            receivedCardId = received?.id,
            profile = PublicProfileView(
                publicProfile,
                profileService.jobsOf(publicProfile.currentJobs, publicProfile.desiredJobs),
            ),
            givenCardName = given?.cardName,
        )
    }

    private fun requireOpen(activity: Activity) {
        if (!contactShareRepository.isEnabled(activity.id)) {
            throw ConflictException(
                "이 활동은 연락처 공유를 쓰지 않습니다",
                "Contact share disabled: ${activity.id}",
                "CONTACT_SHARE_DISABLED",
            )
        }
        if (ContactList.closed(activity, today())) {
            throw ConflictException("참가자 목록이 닫혔습니다", "Contact list closed: ${activity.id}", "CONTACT_LIST_CLOSED")
        }
    }

    private fun notParticipant(userId: UserId, activityId: ActivityId) = ConflictException(
        "확정된 참가자만 목록에 보일 수 있습니다",
        "Not a participant: $userId $activityId",
        "NOT_PARTICIPANT",
    )

    private fun shareOff(userId: UserId, activityId: ActivityId) = ConflictException(
        "목록에 나를 보이게 켜야 다른 참가자를 볼 수 있습니다",
        "Contact share off: $userId $activityId",
        "CONTACT_SHARE_OFF",
    )

    private fun notInList(handle: String) =
        NotFoundException("목록에 없는 참가자입니다", "Not in contact list: $handle", "CONTACT_NOT_IN_LIST")

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private fun today() = LocalDate.now(SEOUL)

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}

// 활동의 연락처 공유: 호스트가 켰는지, 목록을 닫는 날(끝을 모르면 null)
data class ContactShareSettings(val enabled: Boolean, val closesOn: LocalDate?)

// 그 활동에서 내 공유 상태. asked는 "처음 들어가면 묻기"를 이미 물었는지(켜기 · 끄기 · 물음 남기기 가운데 하나를 했는지)
data class MyContactShare(
    val enabled: Boolean,
    val participant: Boolean,
    val shown: Boolean,
    val closesOn: LocalDate?,
    val closed: Boolean,
    val asked: Boolean,
)

// 목록 한 줄: 핸들 · 닉네임 · 사진, 본인 기록으로 참가한 활동인지(바깥 신청 활동), 내가 그 사람에게 지금 건넨 기록 id(거뒀으면 null),
// 그 사람에게서 받은 기록 id(받은 명함 페이지로 간다), 공개 프로필(직업 · 소개를 그린다), 내가 지금 건넨 명함의 이름(본인만 보는 이름)
data class ContactListEntry(
    val handle: String,
    val name: String,
    val imageUrl: String?,
    val selfRecorded: Boolean,
    val givenCardId: CardGrantId?,
    val receivedCardId: CardGrantId?,
    val profile: PublicProfileView,
    val givenCardName: String?,
)
