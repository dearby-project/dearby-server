package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.USER_IDENTITIES
import io.wid.dearby.application.user.IdentityConflicts
import io.wid.dearby.application.user.StoredIdentity
import io.wid.dearby.application.user.required.IdentityField
import io.wid.dearby.application.user.required.IdentityProfile
import io.wid.dearby.application.user.required.UserIdentityRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.IdentityProvider
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.postgresql.util.PSQLException
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset

@Repository
class JooqUserIdentityRepository(private val dslContext: DSLContext) : UserIdentityRepository {

    override fun findUserId(provider: IdentityProvider, subject: String): UserId? =
        dslContext.select(USER_IDENTITIES.USER_ID).from(USER_IDENTITIES)
            .where(USER_IDENTITIES.PROVIDER.eq(provider.name), USER_IDENTITIES.SUBJECT.eq(subject))
            .fetchOne()?.value1()

    // 유일 키 충돌은 제약 이름으로 가려 도메인 충돌로 바꾼다(PostgreSQL 기본 이름: 기본 키 user_identities_pkey, unique (user_id, provider)는 아래 이름)
    override fun create(userId: UserId, profile: IdentityProfile) {
        try {
            dslContext.insertInto(USER_IDENTITIES)
                .set(USER_IDENTITIES.PROVIDER, profile.provider.name)
                .set(USER_IDENTITIES.SUBJECT, profile.subject)
                .set(USER_IDENTITIES.USER_ID, userId)
                .set(USER_IDENTITIES.EMAIL, profile.email)
                .set(USER_IDENTITIES.DISPLAY_NAME, profile.displayName)
                .set(USER_IDENTITIES.AVATAR_URL, profile.avatarUrl)
                .set(USER_IDENTITIES.USERNAME, profile.username)
                .set(USER_IDENTITIES.CREATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .execute()
        } catch (e: DuplicateKeyException) {
            throw when (constraintOf(e)) {
                USER_PROVIDER_KEY -> IdentityConflicts.providerAlreadyLinked(profile.provider)
                else -> IdentityConflicts.identityAlreadyLinked(profile.provider)
            }
        }
    }

    override fun updateProfile(profile: IdentityProfile): UserId? = dslContext.update(USER_IDENTITIES)
        .set(USER_IDENTITIES.EMAIL, profile.email)
        .set(
            USER_IDENTITIES.DISPLAY_NAME,
            profile.sentOrStored(IdentityField.DISPLAY_NAME, USER_IDENTITIES.DISPLAY_NAME, profile.displayName),
        )
        .set(
            USER_IDENTITIES.AVATAR_URL,
            profile.sentOrStored(IdentityField.AVATAR_URL, USER_IDENTITIES.AVATAR_URL, profile.avatarUrl),
        )
        .set(USER_IDENTITIES.USERNAME, profile.username)
        .where(USER_IDENTITIES.PROVIDER.eq(profile.provider.name), USER_IDENTITIES.SUBJECT.eq(profile.subject))
        .returningResult(USER_IDENTITIES.USER_ID)
        .fetchOne(USER_IDENTITIES.USER_ID)

    override fun findAllByUser(userId: UserId): List<StoredIdentity> =
        dslContext.selectFrom(USER_IDENTITIES).where(USER_IDENTITIES.USER_ID.eq(userId)).fetch().map {
            StoredIdentity(
                IdentityProvider.valueOf(it.provider!!),
                it.subject!!,
                it.email,
                it.displayName,
                it.avatarUrl,
                it.username,
                it.createdAt!!,
            )
        }

    override fun delete(provider: IdentityProvider, userId: UserId): Boolean = dslContext.deleteFrom(USER_IDENTITIES)
        .where(USER_IDENTITIES.PROVIDER.eq(provider.name), USER_IDENTITIES.USER_ID.eq(userId))
        .execute() == 1

    // 실려 온 항목은 그 값(null이면 비운다), 실려 오지 않은 항목은 그 칸 자신이라 저장된 값이 그대로 남는다
    private fun IdentityProfile.sentOrStored(field: IdentityField, column: Field<String?>, value: String?) =
        if (field in unsentFields) column else DSL.value(value, column)

    private fun constraintOf(e: DuplicateKeyException): String? = generateSequence<Throwable>(e) { it.cause }
        .filterIsInstance<PSQLException>().firstOrNull()?.serverErrorMessage?.constraint

    private companion object {
        const val USER_PROVIDER_KEY = "user_identities_user_id_provider_key"
    }
}
