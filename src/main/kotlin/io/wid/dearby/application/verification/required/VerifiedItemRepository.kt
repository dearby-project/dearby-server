package io.wid.dearby.application.verification.required

import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.verification.VerifiedItem
import io.wid.dearby.domain.verification.VerifiedSource
import java.time.OffsetDateTime

// 확인 기록 저장소(verified_items). 항목 키는 해시(ItemKeyHasher)로만 받는다. 구현은 adaptor/persistence
interface VerifiedItemRepository {

    /**
     * 그 사용자가 그 출처에서 받은 항목을 남긴다(키 해시 → 항목. 항목의 itemKey와 verifiedAt은 보지 않는다).
     * 이미 있는 항목은 owned와 확인 시각을 새로 하고, 기여 수는 null이 아닌 칸만 새로 한다(null인 칸은 있던 숫자를 둔다.
     * 다만 있던 기록이 countsKeptSince 전의 것이면 그 숫자를 버리고 null로 둔다).
     * 트랜잭션으로 묶지 않는다: 도중에 실패하면 그때까지 넣은 것은 남는다(항목마다 따로인 기록이다).
     * @throws AuthenticationFailedException 사용자가 없을 때(토큰은 맞지만 계정이 지워졌다)
     */
    @Throws(AuthenticationFailedException::class)
    fun save(
        userId: UserId,
        verifiedSource: VerifiedSource,
        verifiedItemsByKeyHash: Map<String, VerifiedItem>,
        at: OffsetDateTime,
        countsKeptSince: OffsetDateTime,
    )

    // 키 해시 가운데 그 사용자가 그 출처에서 verifiedSince부터 받은 적이 있는 것(키 해시 → 항목, itemKey는 키 해시다). 조회 한 번이다
    fun find(
        userId: UserId,
        verifiedSource: VerifiedSource,
        keyHashes: Collection<String>,
        verifiedSince: OffsetDateTime,
    ): Map<String, VerifiedItem>

    // 그 사용자의 그 출처들 기록을 모두 지우고 그 수를 돌려준다
    fun delete(userId: UserId, verifiedSources: Collection<VerifiedSource>): Int

    // verifiedBefore 전에 확인한 기록을 지우고 그 수를 돌려준다
    fun destroyVerifiedBefore(verifiedBefore: OffsetDateTime): Int
}
