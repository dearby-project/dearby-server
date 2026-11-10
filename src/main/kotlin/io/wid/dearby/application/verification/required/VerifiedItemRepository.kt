package io.wid.dearby.application.verification.required

import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.verification.VerifiedItem
import io.wid.dearby.domain.verification.VerifiedSource
import java.time.OffsetDateTime

// 확인 기록 저장소(verified_items). 구현은 adaptor/persistence
interface VerifiedItemRepository {

    /**
     * 그 사용자가 그 출처에서 받은 항목을 남긴다. 이미 있는 항목은 owned와 확인 시각만 새로 한다. 항목 키는 겹치지 않아야 한다.
     * @throws AuthenticationFailedException 사용자가 없을 때(토큰은 맞지만 계정이 지워졌다)
     */
    @Throws(AuthenticationFailedException::class)
    fun save(
        userId: UserId,
        verifiedSource: VerifiedSource,
        verifiedItems: Collection<VerifiedItem>,
        at: OffsetDateTime,
    )

    // 그 사용자가 그 출처에서 받은 적이 있는 항목. 없으면 null
    fun find(userId: UserId, verifiedSource: VerifiedSource, itemKey: String): VerifiedItem?

    // withdrawnBefore 전에 탈퇴한 계정의 기록을 지우고 그 수를 돌려준다
    fun destroyWithdrawnBefore(withdrawnBefore: OffsetDateTime): Int
}
