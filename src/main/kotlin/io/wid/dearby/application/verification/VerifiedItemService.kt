package io.wid.dearby.application.verification

import io.wid.dearby.application.verification.required.ItemKeyHasher
import io.wid.dearby.application.verification.required.VerifiedItemRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.verification.VerifiedItem
import io.wid.dearby.domain.verification.VerifiedSource
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 불러온 항목의 확인 기록(docs/api/project.md "확인 기록", #82). 서버가 바깥에서 목록을 받아 돌려주는 곳(Play Console·App Store Connect의
// 내 앱은 project, GitHub 저장소 목록·가져오기는 profile)이 돌려주는 항목을 여기에 남기고, 프로젝트를 저장할 때 project가 찾아본다.
// 클라이언트가 보낸 값으로는 남기지 않는다. 사용자 id만 참조하고 다른 도메인을 부르지 않는다.
// 항목 키는 해시로만 저장하고(ItemKeyHasher), 기록은 확인 시각부터 Retention.VERIFIED_ITEM 동안만 인정하고 지나면 지운다
@Service
class VerifiedItemService(
    private val verifiedItemRepository: VerifiedItemRepository,
    private val itemKeyHasher: ItemKeyHasher,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 그 사용자가 그 출처에서 방금 받은 목록의 항목을 남긴다. 같은 항목을 다시 받으면 owned와 확인 시각만 새로 한다.
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(AuthenticationFailedException::class)
    @Transactional
    fun record(userId: UserId, verifiedSource: VerifiedSource, verifiedItems: List<VerifiedItem>) {
        val ownedByKeyHash = verifiedItems.associate { keyHash(userId, verifiedSource, it.itemKey) to it.owned }
        if (ownedByKeyHash.isNotEmpty()) verifiedItemRepository.save(userId, verifiedSource, ownedByKeyHash, now())
    }

    // 그 사용자가 그 출처의 목록에서 최근(Retention.VERIFIED_ITEM 안)에 받은 항목. 없으면 null
    @Transactional(readOnly = true)
    fun find(userId: UserId, verifiedSource: VerifiedSource, itemKey: String): VerifiedItem? = verifiedItemRepository
        .find(userId, verifiedSource, keyHash(userId, verifiedSource, itemKey), now() - Retention.VERIFIED_ITEM)
        ?.let { VerifiedItem(itemKey, it.owned) }

    // 하루 한 번 파기: 확인한 지 Retention.VERIFIED_ITEM이 지난 기록. 탈퇴한 계정의 기록도 이 기간 안에 지워진다
    @Transactional
    fun destroyExpired(at: OffsetDateTime) {
        val destroyed = verifiedItemRepository.destroyVerifiedBefore(at - Retention.VERIFIED_ITEM)
        log.info("Retention verified items: destroyed {} items", destroyed)
    }

    private fun keyHash(userId: UserId, verifiedSource: VerifiedSource, itemKey: String) =
        itemKeyHasher.hash(userId, verifiedSource, verifiedSource.itemKey(itemKey))

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)
}
