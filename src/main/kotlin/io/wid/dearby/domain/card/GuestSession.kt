package io.wid.dearby.domain.card

import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

typealias GuestSessionId = UUID
typealias GuestClaimCodeId = UUID

// 게스트 세션(docs/api/card-exchange.md "게스트", 2026-11-16 사용자 결정): 가입하지 않은 사람이 웹에서 일회용 코드를 쓰면 생긴다.
// 세션 값은 만든 응답에 한 번만 나가고 여기에는 없다(저장소는 해시만 둔다). 개인정보를 담지 않는다: 받은 기록(CardGrant.guestSessionId)이
// 이 id를 가리킬 뿐이다. 명함을 받을 때마다 그때부터 TTL로 늘어나고, 지나면 받은 기록과 함께 지운다. 가입한 계정으로 옮기면 지운다
data class GuestSession(val id: GuestSessionId, val createdAt: OffsetDateTime, val expiresAt: OffsetDateTime) {
    companion object {
        // 가입하지 않은 채 두는 기간(계약 "30일", [미정 D-29])
        val TTL: Duration = Duration.ofDays(30)

        fun start(id: GuestSessionId, at: OffsetDateTime) = GuestSession(id, createdAt = at, expiresAt = at + TTL)
    }
}

// 이관 코드: 게스트가 "앱에서 이어받기"로 받는 한 번만 쓰는 코드. 앱 링크(https://<웹>/claim#<코드>)에 세션 값 대신 넣는다.
// 교환 코드(ExchangeCode)와 같은 방식이다: 값은 여기 없고, 한 번 쓰면(usedAt) 끝이고, 새 코드를 만들면 꺼지며(revokedAt), TTL이 지나면
// 못 쓴다. 불변이다
data class GuestClaimCode(
    val id: GuestClaimCodeId,
    val guestSessionId: GuestSessionId,
    val createdAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    val usedAt: OffsetDateTime? = null,
    val revokedAt: OffsetDateTime? = null,
) {
    // 지금 쓸 수 있는지(저장소의 쓰기 조건과 같다)
    fun usable(now: OffsetDateTime): Boolean = usedAt == null && revokedAt == null && expiresAt.isAfter(now)

    companion object {
        // 쓸 수 있는 시간. 앱이 열린 뒤 가입 · 로그인과 프로필 만들기를 마칠 만큼만 둔다(기본값, 확인 필요)
        val TTL: Duration = Duration.ofMinutes(10)

        fun issue(id: GuestClaimCodeId, guestSessionId: GuestSessionId, at: OffsetDateTime) =
            GuestClaimCode(id, guestSessionId, createdAt = at, expiresAt = at + TTL)
    }
}
