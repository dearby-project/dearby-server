package io.wid.dearby.adaptor.persistence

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

    override fun findById(id: UserId): User? {
        if (!dslContext.fetchExists(USERS, USERS.ID.eq(id))) return null
        val roles = dslContext.select(USER_ROLES.ROLE).from(USER_ROLES).where(USER_ROLES.USER_ID.eq(id))
            .fetchInto(UserRole::class.java)
        return User(id, roles)
    }

    override fun findCreatedAt(id: UserId): OffsetDateTime? =
        dslContext.select(USERS.CREATED_AT).from(USERS).where(USERS.ID.eq(id)).fetchOne()?.value1()

    override fun lockForUpdate(id: UserId): Boolean =
        dslContext.selectOne().from(USERS).where(USERS.ID.eq(id)).forUpdate().fetchOne() != null

    override fun delete(id: UserId) {
        dslContext.deleteFrom(USERS).where(USERS.ID.eq(id)).execute()
    }

    override fun create(user: User) {
        dslContext.insertInto(USERS)
            .set(USERS.ID, user.id)
            .set(USERS.CREATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
            .execute()
        user.roles.forEach {
            dslContext.insertInto(USER_ROLES).set(USER_ROLES.USER_ID, user.id).set(USER_ROLES.ROLE, it.name).execute()
        }
    }
}
