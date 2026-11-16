package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.REPORTS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USER_BLOCKS
import io.wid.dearby.application.block.BlockedUser
import io.wid.dearby.application.block.required.BlockRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.report.ReportDomain
import org.jooq.DSLContext
import org.jooq.impl.DSL.and
import org.jooq.impl.DSL.or
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 회원 차단(user_blocks). 차단한 회원의 핸들 · 닉네임 · 사진은 profiles를, 프로필 신고는 reports를 읽기만 한다
@Repository
class JooqBlockRepository(private val dslContext: DSLContext) : BlockRepository {

    override fun save(blockerId: UserId, blockedId: UserId, at: OffsetDateTime): Boolean = try {
        dslContext.insertInto(USER_BLOCKS)
            .set(USER_BLOCKS.BLOCKER_ID, blockerId)
            .set(USER_BLOCKS.BLOCKED_ID, blockedId)
            .set(USER_BLOCKS.CREATED_AT, at)
            .onConflictDoNothing()
            .execute()
        true
    } catch (e: DataIntegrityViolationException) {
        if (constraintOf(e) == BLOCKER_FOREIGN_KEY) false else throw e
    }

    override fun delete(blockerId: UserId, blockedId: UserId): Boolean = dslContext.deleteFrom(USER_BLOCKS)
        .where(USER_BLOCKS.BLOCKER_ID.eq(blockerId), USER_BLOCKS.BLOCKED_ID.eq(blockedId))
        .execute() == 1

    override fun findBlocked(blockerId: UserId): List<BlockedUser> = dslContext
        .select(USER_BLOCKS.BLOCKED_ID, PROFILES.HANDLE, PROFILES.NAME, PROFILES.IMAGE_KEY, USER_BLOCKS.CREATED_AT)
        .from(USER_BLOCKS)
        .join(USERS).on(USERS.ID.eq(USER_BLOCKS.BLOCKED_ID))
        .join(PROFILES).on(PROFILES.USER_ID.eq(USER_BLOCKS.BLOCKED_ID))
        .where(USER_BLOCKS.BLOCKER_ID.eq(blockerId), USERS.DELETED_AT.isNull)
        .orderBy(USER_BLOCKS.CREATED_AT.desc(), USER_BLOCKS.BLOCKED_ID)
        .fetch {
            BlockedUser(
                userId = it.value1()!!,
                handle = it.value2()!!,
                name = it.value3()?.takeIf(String::isNotEmpty) ?: it.value2()!!,
                imageKey = it.value4(),
                blockedAt = it.value5()!!.withOffsetSameInstant(ZoneOffset.UTC),
            )
        }

    override fun findBlockedEitherWay(userId: UserId, others: Collection<UserId>): Set<UserId> {
        if (others.isEmpty()) return emptySet()
        return dslContext.select(USER_BLOCKS.BLOCKER_ID, USER_BLOCKS.BLOCKED_ID)
            .from(USER_BLOCKS)
            .where(
                or(
                    and(USER_BLOCKS.BLOCKER_ID.eq(userId), USER_BLOCKS.BLOCKED_ID.`in`(others)),
                    and(USER_BLOCKS.BLOCKED_ID.eq(userId), USER_BLOCKS.BLOCKER_ID.`in`(others)),
                ),
            )
            .fetch { if (it.value1() == userId) it.value2()!! else it.value1()!! }
            .toSet()
    }

    override fun findReporters(userId: UserId, others: Collection<UserId>): Set<UserId> {
        if (others.isEmpty()) return emptySet()
        return dslContext.selectDistinct(REPORTS.REPORTER_ID)
            .from(REPORTS)
            .where(
                REPORTS.REPORT_DOMAIN.eq(ReportDomain.PROFILE.name),
                REPORTS.TARGET_ID.eq(userId),
                REPORTS.REPORTER_ID.`in`(others),
            )
            .fetch { it.value1()!! }
            .toSet()
    }

    override fun exists(blockerId: UserId, blockedId: UserId): Boolean = dslContext.fetchExists(
        USER_BLOCKS,
        USER_BLOCKS.BLOCKER_ID.eq(blockerId).and(USER_BLOCKS.BLOCKED_ID.eq(blockedId)),
    )

    private companion object {
        const val BLOCKER_FOREIGN_KEY = "user_blocks_blocker_id_fkey"
    }
}
