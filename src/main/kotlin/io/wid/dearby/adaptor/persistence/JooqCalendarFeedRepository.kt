package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.CALENDAR_FEEDS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.calendar.required.CalendarFeedRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.calendar.CalendarFeed
import org.jooq.DSLContext
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.ZoneOffset

// 캘린더 구독 주소(calendar_feeds). 회원마다 한 행이고 토큰은 없고 해시만 있다. 사용자 외래 키 위반은 계정이 지워진 것이다
// (토큰은 1분 동안 남는다)
@Repository
class JooqCalendarFeedRepository(private val dslContext: DSLContext) : CalendarFeedRepository {

    override fun find(userId: UserId): CalendarFeed? = dslContext.selectFrom(CALENDAR_FEEDS)
        .where(CALENDAR_FEEDS.USER_ID.eq(userId))
        .fetchOne()
        ?.let {
            CalendarFeed(it.userId!!, it.id!!, it.tokenHash!!, it.createdAt!!.withOffsetSameInstant(ZoneOffset.UTC))
        }

    override fun createIfAbsent(calendarFeed: CalendarFeed): Boolean = userExists(calendarFeed.userId) {
        insert(calendarFeed).onConflict(CALENDAR_FEEDS.USER_ID).doNothing().execute() == 1
    }

    override fun save(calendarFeed: CalendarFeed) {
        userExists(calendarFeed.userId) {
            insert(calendarFeed)
                .onConflict(CALENDAR_FEEDS.USER_ID)
                .doUpdate()
                .set(CALENDAR_FEEDS.ID, calendarFeed.id)
                .set(CALENDAR_FEEDS.TOKEN_HASH, calendarFeed.tokenHash)
                .set(CALENDAR_FEEDS.CREATED_AT, calendarFeed.createdAt)
                .execute()
        }
    }

    override fun findOwner(tokenHash: String): UserId? = dslContext.select(CALENDAR_FEEDS.USER_ID)
        .from(CALENDAR_FEEDS)
        .join(USERS).on(USERS.ID.eq(CALENDAR_FEEDS.USER_ID))
        .where(CALENDAR_FEEDS.TOKEN_HASH.eq(tokenHash), USERS.DELETED_AT.isNull)
        .fetchOne(CALENDAR_FEEDS.USER_ID)

    private fun insert(calendarFeed: CalendarFeed) = dslContext.insertInto(CALENDAR_FEEDS)
        .set(CALENDAR_FEEDS.USER_ID, calendarFeed.userId)
        .set(CALENDAR_FEEDS.ID, calendarFeed.id)
        .set(CALENDAR_FEEDS.TOKEN_HASH, calendarFeed.tokenHash)
        .set(CALENDAR_FEEDS.CREATED_AT, calendarFeed.createdAt)

    private fun <T> userExists(userId: UserId, write: () -> T): T = try {
        write()
    } catch (e: DataIntegrityViolationException) {
        if (constraintOf(e) != USER_FOREIGN_KEY) throw e
        throw AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: $userId", e)
    }

    private companion object {
        const val USER_FOREIGN_KEY = "calendar_feeds_user_id_fkey"
    }
}
