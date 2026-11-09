package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.UsersRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USER_ROLES
import io.wid.dearby.application.user.required.UserRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset

@Repository
class JooqUserRepository(private val dslContext: DSLContext) : UserRepository {

    override fun findById(id: UserId): User? =
        dslContext.selectFrom(USERS).where(USERS.ID.eq(id)).fetchOne()?.let(::toUser)

    override fun findForUpdate(id: UserId): User? =
        dslContext.selectFrom(USERS).where(USERS.ID.eq(id)).forUpdate().fetchOne()?.let(::toUser)

    override fun create(user: User) {
        dslContext.insertInto(USERS)
            .set(USERS.ID, user.id)
            .set(USERS.CREATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
            .execute()
        user.roles.forEach {
            dslContext.insertInto(USER_ROLES).set(USER_ROLES.USER_ID, user.id).set(USER_ROLES.ROLE, it.name).execute()
        }
    }

    override fun updateDeletedAt(user: User) {
        dslContext.update(USERS).set(USERS.DELETED_AT, user.deletedAt).where(USERS.ID.eq(user.id)).execute()
    }

    override fun deleteWithdrawnBefore(before: OffsetDateTime): Int =
        dslContext.deleteFrom(USERS).where(USERS.DELETED_AT.lt(before)).execute()

    private fun toUser(record: UsersRecord): User {
        val roles = dslContext.select(USER_ROLES.ROLE).from(USER_ROLES).where(USER_ROLES.USER_ID.eq(record.id))
            .fetchInto(UserRole::class.java)
        return User(record.id!!, roles, record.deletedAt)
    }
}
