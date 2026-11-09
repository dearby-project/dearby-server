package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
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

// 연결(user_identities). 끊거나 떼어 낸 행(deleted_at)은 보관만 하고 찾기·고치기는 살아 있는 행(LIVE)만 본다.
// 유일 키는 살아 있는 행에만 있는 부분 유일 인덱스다(V14)
@Repository
class JooqUserIdentityRepository(private val dslContext: DSLContext) : UserIdentityRepository {

    override fun findUserId(provider: IdentityProvider, subject: String): UserId? =
        dslContext.select(USER_IDENTITIES.USER_ID).from(USER_IDENTITIES)
            .where(USER_IDENTITIES.PROVIDER.eq(provider.name), USER_IDENTITIES.SUBJECT.eq(subject), LIVE)
            .fetchOne()?.value1()

    // 유일 키 충돌은 인덱스 이름으로 가려 도메인 충돌로 바꾼다((user_id, provider)는 아래 이름, 그 밖은 (provider, subject))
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

    override fun updateProfile(profile: IdentityProfile) {
        dslContext.update(USER_IDENTITIES)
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
            .where(
                USER_IDENTITIES.PROVIDER.eq(profile.provider.name),
                USER_IDENTITIES.SUBJECT.eq(profile.subject),
                LIVE,
            )
            .execute()
    }

    override fun findAllByUser(userId: UserId): List<StoredIdentity> =
        dslContext.selectFrom(USER_IDENTITIES).where(USER_IDENTITIES.USER_ID.eq(userId), LIVE).fetch().map {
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

    override fun delete(provider: IdentityProvider, userId: UserId, at: OffsetDateTime): Boolean =
        dslContext.update(USER_IDENTITIES)
            .set(USER_IDENTITIES.DELETED_AT, at)
            .where(USER_IDENTITIES.PROVIDER.eq(provider.name), USER_IDENTITIES.USER_ID.eq(userId), LIVE)
            .execute() == 1

    override fun detachAll(userId: UserId, at: OffsetDateTime) {
        dslContext.update(USER_IDENTITIES)
            .set(USER_IDENTITIES.DELETED_AT, at)
            .where(USER_IDENTITIES.USER_ID.eq(userId), LIVE)
            .execute()
    }

    override fun findUserIdsToDetach(withdrawnBefore: OffsetDateTime): List<UserId> =
        dslContext.selectDistinct(USER_IDENTITIES.USER_ID)
            .from(USER_IDENTITIES)
            .join(USERS).on(USERS.ID.eq(USER_IDENTITIES.USER_ID))
            .where(USERS.DELETED_AT.lt(withdrawnBefore), LIVE)
            .fetch(USER_IDENTITIES.USER_ID)
            .filterNotNull()

    // 지울 내용이 남은 행만 바꿔 두 번째부터는 0이다
    override fun eraseWithdrawnBefore(before: OffsetDateTime): Int = dslContext.update(USER_IDENTITIES)
        .setNull(USER_IDENTITIES.EMAIL)
        .setNull(USER_IDENTITIES.DISPLAY_NAME)
        .setNull(USER_IDENTITIES.AVATAR_URL)
        .setNull(USER_IDENTITIES.USERNAME)
        .where(
            USER_IDENTITIES.USER_ID.`in`(DSL.select(USERS.ID).from(USERS).where(USERS.DELETED_AT.lt(before))),
            DSL.coalesce(
                USER_IDENTITIES.EMAIL,
                USER_IDENTITIES.DISPLAY_NAME,
                USER_IDENTITIES.AVATAR_URL,
                USER_IDENTITIES.USERNAME,
            ).isNotNull,
        )
        .execute()

    // 주인이 탈퇴하지 않았거나 탈퇴하기 전에 끊은 연결이다. 탈퇴한 뒤에 끊거나 떼어 낸 연결은 주인 행과 함께 지워진다(2년)
    override fun deleteUnlinkedBefore(before: OffsetDateTime): Int = dslContext.deleteFrom(USER_IDENTITIES)
        .where(
            USER_IDENTITIES.DELETED_AT.lt(before),
            DSL.notExists(
                DSL.selectOne().from(USERS).where(
                    USERS.ID.eq(USER_IDENTITIES.USER_ID),
                    USERS.DELETED_AT.le(USER_IDENTITIES.DELETED_AT),
                ),
            ),
        )
        .execute()

    // 실려 온 항목은 그 값(null이면 비운다), 실려 오지 않은 항목은 그 칸 자신이라 저장된 값이 그대로 남는다
    private fun IdentityProfile.sentOrStored(field: IdentityField, column: Field<String?>, value: String?) =
        if (field in unsentFields) column else DSL.value(value, column)

    private fun constraintOf(e: DuplicateKeyException): String? = generateSequence<Throwable>(e) { it.cause }
        .filterIsInstance<PSQLException>().firstOrNull()?.serverErrorMessage?.constraint

    private companion object {
        const val USER_PROVIDER_KEY = "user_identities_user_id_provider_key"

        // 끊거나 떼어 내지 않은 연결
        val LIVE = USER_IDENTITIES.DELETED_AT.isNull
    }
}
