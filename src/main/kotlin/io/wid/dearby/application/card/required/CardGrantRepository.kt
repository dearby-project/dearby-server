package io.wid.dearby.application.card.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.card.CardGrant
import io.wid.dearby.domain.card.CardGrantId
import io.wid.dearby.domain.card.CardId
import io.wid.dearby.domain.card.GuestSessionId
import java.time.OffsetDateTime

// 건넨 기록 저장소(card_grants). 구현은 adaptor/persistence. 누가 다룰 수 있는지(받은 사람인지 건넨 사람인지)는 CardGrantService가 정한다.
// 목록은 상대가 탈퇴했거나 프로필 내용을 파기한 기록을 뺀다(탈퇴는 users를 읽기만 해서 안다)
@Suppress("TooManyFunctions") // 함수 하나가 쿼리 하나다
interface CardGrantRepository {

    fun find(cardGrantId: CardGrantId): CardGrant?

    // 고치기 전에 그 행을 잠그고(select for update) 읽는다. 받은 사람의 고치기와 건넨 사람의 바꾸기가 서로 덮지 않는다
    fun findForUpdate(cardGrantId: CardGrantId): CardGrant?

    // 그 두 사람 사이의 그 방향 기록. 없으면 null
    fun findByPair(giverId: UserId, receiverId: UserId): CardGrant?

    // 다시 건네기 전에 그 행을 잠그고 읽는다
    fun findByPairForUpdate(giverId: UserId, receiverId: UserId): CardGrant?

    // 내가 받은 기록: 최근에 처음 만난 순(다시 교환해도 자리가 바뀌지 않는다). metActivityId를 주면 그 활동에서 만난 것만
    fun findAllReceived(receiverId: UserId, metActivityId: ActivityId?): List<CardGrant>

    // 그 사람이 그 게스트 세션에게 건넨 기록. 없으면 null
    fun findByGuest(giverId: UserId, guestSessionId: GuestSessionId): CardGrant?

    // 다시 건네기 전에 그 행을 잠그고 읽는다
    fun findByGuestForUpdate(giverId: UserId, guestSessionId: GuestSessionId): CardGrant?

    // 그 게스트 세션이 받은 기록: 최근에 처음 만난 순(회원의 받은 목록과 같다)
    fun findAllReceivedByGuest(guestSessionId: GuestSessionId): List<CardGrant>

    // 이관하기 전에 그 게스트 세션이 받은 기록을 모두(건넨 사람이 탈퇴한 것도) 잠그고 읽는다
    fun findAllByGuestForUpdate(guestSessionId: GuestSessionId): List<CardGrant>

    // 내가 건넨 기록: 마지막으로 건넨(교환한) 때가 최근인 순(거둔 기록, 게스트에게 건넨 기록 포함)
    fun findAllGiven(giverId: UserId): List<CardGrant>

    // 새 기록을 넣는다. 만든 · 고친 시각은 at
    fun create(cardGrant: CardGrant, at: OffsetDateTime)

    // 명함 · 건넨 길 · 활동 · 건넨 시각 · 받은 사람의 기록(만난 시각, 만난 활동, 메모) · 받은 쪽(이관)을 바꾼다
    fun update(cardGrant: CardGrant, at: OffsetDateTime)

    fun delete(cardGrantId: CardGrantId)

    // 그 명함을 건넨 기록의 수(상대가 탈퇴했어도 센다)
    fun countByCard(cardId: CardId): Int

    // 그 명함을 건넨 기록을 다른 명함으로 옮긴다(to가 null이면 거둔다). 바꾼 수
    fun moveCard(from: CardId, to: CardId?, at: OffsetDateTime): Int

    // 그 사람이 가장 최근에 건넨 명함(거둔 기록은 뺀다). activityId를 주면 그 활동에서 건넨 것 가운데서 찾는다. 없으면 null
    fun findLastGivenCardId(giverId: UserId, activityId: ActivityId?): CardId?

    // before 전에 탈퇴한 계정이 건넸거나 받은 기록을 지우고 그 수를 돌려준다
    fun destroyWithdrawnBefore(before: OffsetDateTime): Int
}
