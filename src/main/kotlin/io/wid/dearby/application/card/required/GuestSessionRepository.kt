package io.wid.dearby.application.card.required

import io.wid.dearby.domain.card.GuestClaimCode
import io.wid.dearby.domain.card.GuestClaimCodeId
import io.wid.dearby.domain.card.GuestSession
import io.wid.dearby.domain.card.GuestSessionId
import java.time.OffsetDateTime

// 게스트 세션과 이관 코드 저장소(guest_sessions · guest_claim_codes). 세션 값 · 코드 값은 저장하지 않고 해시(SHA-256 hex)로만 넣고
// 찾는다. 구현은 adaptor/persistence
interface GuestSessionRepository {

    fun create(guestSession: GuestSession, tokenHash: String)

    // 그 값의 살아 있는(at에 지나지 않은) 세션. 없으면 null
    fun findByHash(tokenHash: String, at: OffsetDateTime): GuestSession?

    // 살아 있는 세션의 행을 잠근다(select for update). 받기와 이관이 같은 세션을 차례로 다룬다. 없거나 지났으면 false
    fun lock(guestSessionId: GuestSessionId, at: OffsetDateTime): Boolean

    fun extend(guestSessionId: GuestSessionId, expiresAt: OffsetDateTime)

    // 세션을 지운다. 이관 코드와 남은 받은 기록(FK cascade)도 함께 지워진다
    fun delete(guestSessionId: GuestSessionId)

    // before 전에 끝난(expires_at) 세션을 받은 기록과 함께 지우고 세션 수를 돌려준다
    fun deleteExpiredBefore(before: OffsetDateTime): Int

    fun createClaimCode(guestClaimCode: GuestClaimCode, codeHash: String)

    // 그 세션의 아직 쓰지 않은 이관 코드를 모두 끈다
    fun revokeClaimCodes(guestSessionId: GuestSessionId, at: OffsetDateTime): Int

    fun findClaimCodeByHash(codeHash: String): GuestClaimCode?

    // 쓸 수 있는 이관 코드를 쓴 것으로 표시한다. 조건을 붙인 update 하나라 동시에 불러도 한 번만 true다
    fun consumeClaimCode(guestClaimCodeId: GuestClaimCodeId, at: OffsetDateTime): Boolean

    // before 전에 끝난 이관 코드를 지우고 그 수를 돌려준다
    fun deleteClaimCodesExpiredBefore(before: OffsetDateTime): Int
}
