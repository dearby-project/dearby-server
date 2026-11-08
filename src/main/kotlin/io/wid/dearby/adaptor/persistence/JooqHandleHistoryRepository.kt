package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.HANDLE_HISTORY
import io.wid.dearby.application.profile.required.HandleHistoryRepository
import io.wid.dearby.domain.UserId
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 옛 핸들 기록(handle_history). 핸들마다 마지막으로 놓은 기록 하나만 둔다(막는 기간이 지난 행은 조회에서 거른다)
@Repository
class JooqHandleHistoryRepository(private val dslContext: DSLContext) : HandleHistoryRepository {

    override fun save(handle: String, userId: UserId, releasedAt: OffsetDateTime) {
        dslContext.insertInto(HANDLE_HISTORY)
            .set(HANDLE_HISTORY.HANDLE, handle)
            .set(HANDLE_HISTORY.USER_ID, userId)
            .set(HANDLE_HISTORY.RELEASED_AT, releasedAt)
            .onConflict(HANDLE_HISTORY.HANDLE)
            .doUpdate()
            .set(HANDLE_HISTORY.USER_ID, userId)
            .set(HANDLE_HISTORY.RELEASED_AT, releasedAt)
            .execute()
    }

    override fun findOwner(handle: String, releasedAfter: OffsetDateTime): UserId? =
        dslContext.select(HANDLE_HISTORY.USER_ID).from(HANDLE_HISTORY)
            .where(HANDLE_HISTORY.HANDLE.eq(handle), HANDLE_HISTORY.RELEASED_AT.gt(releasedAfter))
            .fetchOne()?.value1()

    override fun delete(handle: String, userId: UserId) {
        dslContext.deleteFrom(HANDLE_HISTORY)
            .where(HANDLE_HISTORY.HANDLE.eq(handle), HANDLE_HISTORY.USER_ID.eq(userId))
            .execute()
    }
}
