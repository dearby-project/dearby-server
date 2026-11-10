package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.VERIFIED_ITEMS
import io.wid.dearby.application.verification.required.VerifiedItemRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.verification.VerifiedItem
import io.wid.dearby.domain.verification.VerifiedSource
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 확인 기록(verified_items). item_key에는 키의 해시(hex 64자)만 온다. (사용자, 출처, 항목 키)가 키라 다시 받은 항목은 insert … on conflict로 owned·기여 수(얻은 칸만)와 시각을 새로 한다
@Repository
class JooqVerifiedItemRepository(private val dslContext: DSLContext) : VerifiedItemRepository {

    // 목록 하나가 수천 개일 수 있어(Play Console 5000개까지) 여러 행을 한 문장으로 넣되 문장 하나가 너무 커지지 않게 나눈다.
    // 키 해시 순으로 넣는다: 같은 사용자의 두 목록(공개 저장소·가져오기)이 겹치는 행을 동시에 새로 해도 행을 잠그는 순서가 같아 교착이 나지 않는다.
    // 사용자 FK 위반은 계정이 지워진 것이다(토큰은 1분 동안 남는다)
    override fun save(
        userId: UserId,
        verifiedSource: VerifiedSource,
        verifiedItemsByKeyHash: Map<String, VerifiedItem>,
        at: OffsetDateTime,
        countsKeptSince: OffsetDateTime,
    ) {
        try {
            verifiedItemsByKeyHash.entries.sortedBy { it.key }.chunked(ROWS_PER_STATEMENT).forEach { chunk ->
                val insert = dslContext.insertInto(
                    VERIFIED_ITEMS,
                    VERIFIED_ITEMS.USER_ID,
                    VERIFIED_ITEMS.VERIFIED_SOURCE,
                    VERIFIED_ITEMS.ITEM_KEY,
                    VERIFIED_ITEMS.OWNED,
                    VERIFIED_ITEMS.COMMIT_COUNT,
                    VERIFIED_ITEMS.ISSUE_COUNT,
                    VERIFIED_ITEMS.PULL_REQUEST_COUNT,
                    VERIFIED_ITEMS.VERIFIED_AT,
                )
                chunk.forEach { (keyHash, item) ->
                    insert.values(
                        userId,
                        verifiedSource.name,
                        keyHash,
                        item.owned,
                        item.commitCount,
                        item.issueCount,
                        item.pullRequestCount,
                        at,
                    )
                }
                insert.onConflict(VERIFIED_ITEMS.USER_ID, VERIFIED_ITEMS.VERIFIED_SOURCE, VERIFIED_ITEMS.ITEM_KEY)
                    .doUpdate()
                    .set(VERIFIED_ITEMS.OWNED, DSL.excluded(VERIFIED_ITEMS.OWNED))
                    .set(VERIFIED_ITEMS.COMMIT_COUNT, kept(VERIFIED_ITEMS.COMMIT_COUNT, countsKeptSince))
                    .set(VERIFIED_ITEMS.ISSUE_COUNT, kept(VERIFIED_ITEMS.ISSUE_COUNT, countsKeptSince))
                    .set(VERIFIED_ITEMS.PULL_REQUEST_COUNT, kept(VERIFIED_ITEMS.PULL_REQUEST_COUNT, countsKeptSince))
                    .set(VERIFIED_ITEMS.VERIFIED_AT, DSL.excluded(VERIFIED_ITEMS.VERIFIED_AT))
                    .execute()
            }
        } catch (e: DataIntegrityViolationException) {
            if (constraintOf(e) != USER_FOREIGN_KEY) throw e
            throw AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: $userId", e)
        }
    }

    override fun find(
        userId: UserId,
        verifiedSource: VerifiedSource,
        keyHashes: Collection<String>,
        verifiedSince: OffsetDateTime,
    ): Map<String, VerifiedItem> = dslContext.selectFrom(VERIFIED_ITEMS)
        .where(
            VERIFIED_ITEMS.USER_ID.eq(userId),
            VERIFIED_ITEMS.VERIFIED_SOURCE.eq(verifiedSource.name),
            VERIFIED_ITEMS.ITEM_KEY.`in`(keyHashes),
            VERIFIED_ITEMS.VERIFIED_AT.ge(verifiedSince),
        )
        .fetch()
        .associate {
            it.itemKey!! to
                VerifiedItem(it.itemKey!!, it.owned, it.commitCount, it.issueCount, it.pullRequestCount, it.verifiedAt)
        }

    override fun delete(userId: UserId, verifiedSources: Collection<VerifiedSource>): Int =
        dslContext.deleteFrom(VERIFIED_ITEMS)
            .where(
                VERIFIED_ITEMS.USER_ID.eq(userId),
                VERIFIED_ITEMS.VERIFIED_SOURCE.`in`(verifiedSources.map { it.name }),
            )
            .execute()

    override fun destroyVerifiedBefore(verifiedBefore: OffsetDateTime): Int =
        dslContext.deleteFrom(VERIFIED_ITEMS).where(VERIFIED_ITEMS.VERIFIED_AT.lt(verifiedBefore)).execute()

    // 기여 수: 새 값이 null인 칸(이번에 얻지 못했다)은 이미 있는 숫자를 덮지 않는다. 다만 있던 기록이 since 전의 것이면
    // (인정 기간이 지났는데 아직 지워지지 않았다) 옛 숫자를 버리고 null로 둔다: 옛 숫자의 수명이 새 시각으로 늘어나지 않게 한다
    private fun kept(count: Field<Int?>, since: OffsetDateTime): Field<Int?> =
        DSL.coalesce(DSL.excluded(count), DSL.`when`(VERIFIED_ITEMS.VERIFIED_AT.ge(since), count))

    private companion object {
        const val USER_FOREIGN_KEY = "verified_items_user_id_fkey"
        const val ROWS_PER_STATEMENT = 1000
    }
}
