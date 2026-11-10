package io.wid.dearby.application.verification

import io.wid.dearby.application.verification.required.ItemKeyHasher
import io.wid.dearby.application.verification.required.VerifiedItemRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.verification.VerifiedItem
import io.wid.dearby.domain.verification.VerifiedSource
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 불러온 항목의 확인 기록(docs/api/project.md "확인 기록", #82). 서버가 바깥에서 목록을 받아 돌려주는 곳(Play Console·App Store Connect의
// 내 앱은 project, GitHub 저장소 목록·가져오기는 profile)이 돌려주는 항목을 여기에 남기고, 프로젝트를 저장할 때 project가 찾아본다.
// GitHub 저장소의 기여 수(#84)도 profile이 센 숫자를 같은 방식으로 남기고(출처 GITHUB_CONTRIBUTION) project가 저장할 때 찾아본다.
// 클라이언트가 보낸 값으로는 남기지 않는다. 사용자 id만 참조하고 다른 도메인을 부르지 않는다.
// 항목 키는 해시로만 저장하고(ItemKeyHasher), 기록은 확인 시각부터 Retention.VERIFIED_ITEM 동안만 인정하고 지나면 지운다
@Service
class VerifiedItemService(
    private val verifiedItemRepository: VerifiedItemRepository,
    private val itemKeyHasher: ItemKeyHasher,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 그 사용자가 그 출처에서 방금 받은 목록의 항목을 남긴다. 같은 항목을 다시 받으면 owned와 확인 시각을 새로 하고 기여 수는 얻은 칸만 새로 한다
     * (얻지 못한 칸은 앞서 기록한 숫자를 두되, 그 기록이 Retention.VERIFIED_ITEM을 지났으면 null로 둔다).
     * 남기지 못해도(DB 오류) 실패로 돌리지 않는다: 목록은 이미 받았고 1회용 인가 code는 쓰였으므로 부른 쪽이 목록을 그대로 돌려주게 한다.
     * 남기지 못한 항목은 저장할 때 확인 값이 붙지 않을 뿐이다. 건수와 예외 종류만 로그에 남긴다(키는 남기지 않는다).
     * 트랜잭션을 열지 않는다(문장마다 따로 끝난다). 부르는 쪽(목록 조회)도 트랜잭션 밖이라 실패가 다른 쓰기를 되돌리지 않는다.
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(AuthenticationFailedException::class)
    fun record(userId: UserId, verifiedSource: VerifiedSource, verifiedItems: List<VerifiedItem>) {
        val verifiedItemsByKeyHash = verifiedItems.associateBy { keyHash(userId, verifiedSource, it.itemKey) }
        if (verifiedItemsByKeyHash.isEmpty()) return
        try {
            val now = now()
            verifiedItemRepository.save(
                userId,
                verifiedSource,
                verifiedItemsByKeyHash,
                now,
                now - Retention.VERIFIED_ITEM,
            )
        } catch (e: DataAccessException) {
            log.warn(
                "Verified items not recorded: {} {} items, {}",
                verifiedSource,
                verifiedItemsByKeyHash.size,
                e.javaClass.simpleName,
            )
        }
    }

    // 넘긴 키 가운데 그 사용자가 그 출처의 목록에서 최근(Retention.VERIFIED_ITEM 안)에 받은 항목(넘긴 키 → 항목). 조회 한 번이다
    fun find(userId: UserId, verifiedSource: VerifiedSource, itemKeys: Collection<String>): Map<String, VerifiedItem> {
        if (itemKeys.isEmpty()) return emptyMap()
        val keyHashes = itemKeys.associateWith { keyHash(userId, verifiedSource, it) }
        val found =
            verifiedItemRepository.find(userId, verifiedSource, keyHashes.values, now() - Retention.VERIFIED_ITEM)
        return keyHashes.mapNotNull { (itemKey, keyHash) ->
            found[keyHash]?.let { itemKey to it.copy(itemKey = itemKey) }
        }
            .toMap()
    }

    // 그 사용자의 그 출처들 기록을 지운다(바깥 계정의 연결을 끊을 때: 다른 계정으로 다시 연결한 뒤 옛 계정의 기록이 섞이지 않게 한다).
    // 지우지 못해도(DB 오류) 실패로 돌리지 않는다: 부른 쪽의 일(끊기)은 이미 끝났고 남은 기록은 7일 뒤 지워진다
    fun forget(userId: UserId, vararg verifiedSources: VerifiedSource) {
        try {
            verifiedItemRepository.delete(userId, verifiedSources.toList())
        } catch (e: DataAccessException) {
            log.warn("Verified items not forgotten: {}, {}", verifiedSources.toList(), e.javaClass.simpleName)
        }
    }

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
