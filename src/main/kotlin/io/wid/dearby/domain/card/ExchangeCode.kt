package io.wid.dearby.domain.card

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

typealias ExchangeCodeId = UUID

// QR 교환의 일회용 코드(docs/api/card-exchange.md "일회용 코드", 2026-11-16 사용자 결정). 로그인의 인가 코드와 같은 방식이다:
// 코드 값은 만든 응답에 한 번만 나가고 여기에는 없다(저장소는 해시만 둔다). 만든 사람(userId) · 건넬 명함(cardId) · QR을 띄운
// 활동(activityId)이 묶여 있어 찍은 쪽이 바꿀 수 없다. 한 번 쓰면(usedAt) 끝이고, 새 코드를 만들거나 QR 화면을 닫으면
// 꺼지며(revokedAt), TTL이 지나면 못 쓴다. 불변이다
data class ExchangeCode(
    val id: ExchangeCodeId,
    val userId: UserId,
    val cardId: CardId,
    val activityId: ActivityId?,
    val createdAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    val usedAt: OffsetDateTime? = null,
    val usedBy: UserId? = null, // 쓴 사람(V53). 만든 사람에게만 보인다. 그 사람의 프로필 행이 지워지면 null
    val revokedAt: OffsetDateTime? = null,
    val usedByGuest: GuestSessionId? = null, // 쓴 쪽이 게스트면 그 세션(V56). 이관하면 usedBy로 옮긴다. 세션이 지워지면 null
) {
    // 만든 사람에게 보이는 상태. 끈 코드는 없는 것(NONE)으로 보인다
    fun status(now: OffsetDateTime): ExchangeCodeStatus = when {
        usedAt != null -> ExchangeCodeStatus.USED
        revokedAt != null -> ExchangeCodeStatus.NONE
        !expiresAt.isAfter(now) -> ExchangeCodeStatus.EXPIRED
        else -> ExchangeCodeStatus.ACTIVE
    }

    // 지금 쓸 수 있는지(저장소의 쓰기 조건과 같다)
    fun usable(now: OffsetDateTime): Boolean = status(now) == ExchangeCodeStatus.ACTIVE

    companion object {
        // 쓸 수 있는 시간. 화면을 캡처해 돌려도 쓸 수 없게 짧게 둔다(계약 "1분", [미정 D-28])
        val TTL: Duration = Duration.ofSeconds(60)

        fun issue(id: ExchangeCodeId, userId: UserId, cardId: CardId, activityId: ActivityId?, at: OffsetDateTime) =
            ExchangeCode(id, userId, cardId, activityId, createdAt = at, expiresAt = at + TTL)
    }
}

// 만든 사람이 QR 화면을 새로 고칠 때 보는 상태. NONE은 코드가 없거나 꺼진 것이다
enum class ExchangeCodeStatus { ACTIVE, USED, EXPIRED, NONE }
