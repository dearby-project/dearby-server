package io.wid.dearby.domain.card

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.profile.requireText
import io.wid.dearby.domain.profile.trimmedOrNull
import java.time.OffsetDateTime
import java.util.Optional
import java.util.UUID

typealias CardGrantId = UUID

// 건넨 길. 지금은 QR뿐이다: QR을 찍어 받은 것과, 그렇게 받은 사람이 "나도 명함 주기"로 돌려 건넨 것 모두 QR이다(만난 곳이 같다).
// 참가자 목록 공유(PARTICIPANT_LIST)는 다음 단계라 값만 둔다.
// 늘릴 때는 card_grants_source_check와 함께 바꾼다
enum class GrantSource { QR, PARTICIPANT_LIST }

// 건넨 기록(docs/api/card-exchange.md): 건넨 사람(giverId)이 받은 사람(receiverId)에게 건넨 명함. 한 사람에게는 하나뿐이고
// 다시 건네면 같은 기록을 고친다. 받은 사람의 연락처함 한 줄이기도 해서 id는 명함 id와 따로다(받은 사람은 명함 id를 보지 못한다).
// cardId가 null이면 거둔 것이다: 기록은 남고 받은 사람에게는 공개 프로필만 보인다.
// activityId · givenAt은 마지막으로 건넬 때 QR을 띄운 활동과 그 시각이고 건넨 사람 쪽 값이다(활동마다 마지막에 고른 명함을 찾는다).
// metAt · metActivityId · memo는 받은 사람의 기록이다: 처음 건넬 때의 시각 · 활동으로 시작하고(처음 만난 곳) 뒤의 교환이 덮지 않는다
// (2026-11-16 사용자 결정). metActivityId는 받은 사람이 고칠 수 있다.
// 받은 쪽은 회원(receiverId)이거나 게스트 세션(guestSessionId)이다. 둘 가운데 하나만 있다(V56). 게스트가 가입해 옮기면(claimedBy)
// 같은 기록의 받은 쪽이 회원으로 바뀐다.
// 불변이고 바꾸기는 메서드가 새 기록을 돌려준다. 규칙은 init이 본다(#35)
data class CardGrant(
    val id: CardGrantId,
    val giverId: UserId,
    val receiverId: UserId?,
    val cardId: CardId?,
    val source: GrantSource,
    val activityId: ActivityId?,
    val metActivityId: ActivityId?,
    val metAt: OffsetDateTime,
    val memo: String?,
    val givenAt: OffsetDateTime,
    val guestSessionId: GuestSessionId? = null,
) {
    init {
        check(giverId != receiverId) { "Card grant to self: $giverId" }
        check((receiverId == null) != (guestSessionId == null)) { "Card grant needs one receiver: $id" }
        requireText(memo, "메모", MEMO_MAX, multiline = true)
    }

    val revoked: Boolean get() = cardId == null

    // 같은 사람에게 다시 건넨 기록: 명함과 건넨 길, 건넨 사람 쪽의 활동 · 시각을 새 것으로 바꾼다(거뒀던 기록도 다시 건넨 것이 된다).
    // 받은 사람의 기록(처음 만난 시각 · 만난 활동 · 메모)은 그대로다: 받은 사람이 손으로 붙인 활동도, 거뒀던 기록의 것도 남는다
    fun givenAgain(cardId: CardId, source: GrantSource, activityId: ActivityId?, at: OffsetDateTime): CardGrant =
        copy(cardId = cardId, source = source, activityId = activityId, givenAt = at)

    // 건넨 사람이 다른 명함으로 바꾼 기록(거뒀던 기록에 다시 건네는 것 포함). 받은 사람에게 알리지 않는다
    fun switchedTo(cardId: CardId): CardGrant = copy(cardId = cardId)

    // 건넨 사람이 거둔 기록
    fun revoke(): CardGrant = copy(cardId = null)

    // 게스트가 받은 기록을 가입한 계정으로 옮긴 기록(이관): 받은 쪽만 회원으로 바뀌고 나머지(id, 만난 시각 · 활동, 명함)는 그대로다
    fun claimedBy(userId: UserId): CardGrant = copy(receiverId = userId, guestSessionId = null)

    // 이관할 계정이 같은 사람의 명함을 이미 받았을 때 합친 기록(이 기록이 남고 게스트의 기록은 지운다). 처음 만난 시각 · 활동은 이른
    // 쪽의 것을, 명함과 건넨 사람 쪽의 활동 · 시각은 나중에 건넨 쪽의 것(거뒀으면 거둔 대로)을 남긴다. 메모는 회원의 것이다
    fun absorbing(guest: CardGrant): CardGrant {
        val metEarlier = guest.metAt.isBefore(metAt)
        val givenLater = guest.givenAt.isAfter(givenAt)
        return copy(
            metAt = if (metEarlier) guest.metAt else metAt,
            metActivityId = if (metEarlier) guest.metActivityId else metActivityId,
            cardId = if (givenLater) guest.cardId else cardId,
            source = if (givenLater) guest.source else source,
            activityId = if (givenLater) guest.activityId else activityId,
            givenAt = if (givenLater) guest.givenAt else givenAt,
        )
    }

    /**
     * 받은 사람이 메모 · 만난 활동을 고친 기록. null인 칸은 보내지 않은 것이라 그대로 둔다. 메모는 앞뒤 공백을 지우고 \r\n을 \n으로
     * 바꾸며 빈 문자열이면 비운다. 만난 활동은 빈 Optional이면 비운다(그 활동이 받은 사람이 참가한 활동인지는 application이 본다).
     * @throws InvalidInputException 메모가 MEMO_MAX자를 넘거나 쓸 수 없는 문자가 들었을 때
     */
    @Throws(InvalidInputException::class)
    fun annotate(memo: String?, metActivityId: Optional<ActivityId>?): CardGrant = copy(
        memo = if (memo == null) this.memo else trimmedOrNull(memo.replace("\r\n", "\n")),
        metActivityId = if (metActivityId == null) this.metActivityId else metActivityId.orElse(null),
    )

    companion object {
        const val MEMO_MAX = 300 // card_grants.memo

        // 처음 건넨 기록. metAt은 만난 시각이고 따로 주지 않으면 지금(at)이다. "나도 명함 주기"로 돌려 건넬 때는 먼저 받은 기록의
        // 만난 시각을 준다: 두 사람이 서로의 연락처함에서 같은 날 같은 곳에서 만난 것으로 남는다
        @Suppress("LongParameterList") // 건넨 기록의 칸이다
        fun given(
            id: CardGrantId,
            giverId: UserId,
            receiverId: UserId,
            cardId: CardId,
            source: GrantSource,
            activityId: ActivityId?,
            at: OffsetDateTime,
            metAt: OffsetDateTime = at,
        ) = CardGrant(
            id = id,
            giverId = giverId,
            receiverId = receiverId,
            cardId = cardId,
            source = source,
            activityId = activityId,
            metActivityId = activityId,
            metAt = metAt,
            memo = null,
            givenAt = at,
        )

        // 게스트 세션에게 처음 건넨 기록(QR을 게스트가 찍었다)
        fun givenToGuest(
            id: CardGrantId,
            giverId: UserId,
            guestSessionId: GuestSessionId,
            cardId: CardId,
            activityId: ActivityId?,
            at: OffsetDateTime,
        ) = CardGrant(
            id = id,
            giverId = giverId,
            receiverId = null,
            cardId = cardId,
            source = GrantSource.QR,
            activityId = activityId,
            metActivityId = activityId,
            metAt = at,
            memo = null,
            givenAt = at,
            guestSessionId = guestSessionId,
        )
    }
}
