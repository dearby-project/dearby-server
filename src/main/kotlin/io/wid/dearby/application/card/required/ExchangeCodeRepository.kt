package io.wid.dearby.application.card.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.card.ExchangeCode
import io.wid.dearby.domain.card.ExchangeCodeId
import io.wid.dearby.domain.card.GuestSessionId
import java.time.OffsetDateTime

// QR 교환의 일회용 코드 저장소(card_exchange_codes). 코드 값은 저장하지 않고 해시(SHA-256 hex)로만 넣고 찾는다. 구현은 adaptor/persistence
interface ExchangeCodeRepository {

    fun create(exchangeCode: ExchangeCode, codeHash: String)

    // 그 사람의 아직 쓰지 않은 코드를 모두 끈다(at에 끈 것으로 표시). 끈 수
    fun revokeUnused(userId: UserId, at: OffsetDateTime): Int

    // 그 사람이 가장 최근에 만든 코드. 없으면 null
    fun findLatest(userId: UserId): ExchangeCode?

    fun findByHash(codeHash: String): ExchangeCode?

    // 쓸 수 있는 코드(쓰지 않았고 끄지 않았고 at에 지나지 않은)를 usedBy가 쓴 것으로 표시한다. 조건을 붙인 update 하나라 동시에
    // 불러도 한 번만 true다
    fun consume(exchangeCodeId: ExchangeCodeId, usedBy: UserId, at: OffsetDateTime): Boolean

    // consume과 같되 쓴 쪽이 게스트 세션이다
    fun consumeByGuest(exchangeCodeId: ExchangeCodeId, guestSessionId: GuestSessionId, at: OffsetDateTime): Boolean

    // 그 게스트 세션이 쓴 코드를 그 회원이 쓴 것으로 옮긴다(이관). 바꾼 수
    fun moveGuestUse(guestSessionId: GuestSessionId, userId: UserId): Int

    // before 전에 끝난(expires_at) 코드를 지우고 그 수를 돌려준다
    fun deleteExpiredBefore(before: OffsetDateTime): Int
}
