package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ProfilesRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILE_SOCIAL_LINKS
import io.wid.dearby.application.profile.ProfileErrors
import io.wid.dearby.application.profile.required.ProfileRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.profile.HandleProblem
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.profile.ProfileFields
import io.wid.dearby.domain.profile.SocialLink
import io.wid.dearby.domain.profile.SocialLinkType
import org.jooq.DSLContext
import org.postgresql.util.PSQLException
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 프로필(profiles)과 소셜 링크(profile_social_links). 소셜 링크는 고칠 때 지우고 다시 넣는다(종류마다 하나라 몇 줄 안 된다)
@Repository
class JooqProfileRepository(private val dslContext: DSLContext) : ProfileRepository {

    override fun find(userId: UserId): Profile? =
        dslContext.selectFrom(PROFILES).where(PROFILES.USER_ID.eq(userId)).fetchOne()?.let(::toProfile)

    override fun findByHandle(handle: String): Profile? =
        dslContext.selectFrom(PROFILES).where(PROFILES.HANDLE.eq(handle)).fetchOne()?.let(::toProfile)

    override fun lockHandle(userId: UserId): String? = dslContext.select(PROFILES.HANDLE).from(PROFILES)
        .where(PROFILES.USER_ID.eq(userId))
        .forUpdate()
        .fetchOne()?.value1()

    // 유일 키 충돌은 제약 이름으로 가린다(PostgreSQL 기본 이름: 기본 키 profiles_pkey, handle의 unique는 아래 이름)
    override fun create(profile: Profile) {
        val now = now()
        try {
            dslContext.insertInto(PROFILES)
                .set(PROFILES.USER_ID, profile.userId)
                .set(PROFILES.HANDLE, profile.handle)
                .set(PROFILES.NAME, profile.fields.name)
                .set(PROFILES.JOB, profile.fields.job)
                .set(PROFILES.BIO, profile.fields.bio)
                .set(PROFILES.BIO_LINK, profile.fields.bioLink)
                .set(PROFILES.CREATED_AT, now)
                .set(PROFILES.UPDATED_AT, now)
                .execute()
        } catch (e: DuplicateKeyException) {
            throw if (constraintOf(e) == HANDLE_KEY) {
                ProfileErrors.handle(HandleProblem.TAKEN, profile.handle)
            } else {
                ProfileErrors.alreadyExists(profile.userId)
            }
        }
        insertSocialLinks(profile.userId, profile.fields.socialLinks)
    }

    // 프로필 행을 먼저 고쳐(행 잠금) 같은 사용자의 저장이 겹쳐도 소셜 링크가 섞이지 않는다
    override fun updateFields(userId: UserId, fields: ProfileFields): Boolean {
        val updated = dslContext.update(PROFILES)
            .set(PROFILES.NAME, fields.name)
            .set(PROFILES.JOB, fields.job)
            .set(PROFILES.BIO, fields.bio)
            .set(PROFILES.BIO_LINK, fields.bioLink)
            .set(PROFILES.UPDATED_AT, now())
            .where(PROFILES.USER_ID.eq(userId))
            .execute() == 1
        if (updated) {
            dslContext.deleteFrom(PROFILE_SOCIAL_LINKS).where(PROFILE_SOCIAL_LINKS.USER_ID.eq(userId)).execute()
            insertSocialLinks(userId, fields.socialLinks)
        }
        return updated
    }

    // 여기서 날 수 있는 유일 키 충돌은 handle(profiles_handle_key)뿐이다
    override fun updateHandle(userId: UserId, handle: String) {
        try {
            dslContext.update(PROFILES)
                .set(PROFILES.HANDLE, handle)
                .set(PROFILES.UPDATED_AT, now())
                .where(PROFILES.USER_ID.eq(userId))
                .execute()
        } catch (_: DuplicateKeyException) {
            throw ProfileErrors.handle(HandleProblem.TAKEN, handle)
        }
    }

    private fun insertSocialLinks(userId: UserId, socialLinks: List<SocialLink>) {
        socialLinks.forEach {
            dslContext.insertInto(PROFILE_SOCIAL_LINKS)
                .set(PROFILE_SOCIAL_LINKS.USER_ID, userId)
                .set(PROFILE_SOCIAL_LINKS.TYPE, it.type.name)
                .set(PROFILE_SOCIAL_LINKS.URL, it.url)
                .execute()
        }
    }

    private fun toProfile(record: ProfilesRecord): Profile {
        val userId = record.userId!!
        val socialLinks = dslContext.selectFrom(PROFILE_SOCIAL_LINKS)
            .where(PROFILE_SOCIAL_LINKS.USER_ID.eq(userId))
            .fetch()
            .map { SocialLink(SocialLinkType.valueOf(it.type!!), it.url!!) }
            .sortedBy { it.type }
        val fields = ProfileFields(record.name!!, record.job, record.bio, record.bioLink, socialLinks)
        return Profile(userId, record.handle!!, fields)
    }

    private fun constraintOf(e: DuplicateKeyException): String? = generateSequence<Throwable>(e) { it.cause }
        .filterIsInstance<PSQLException>().firstOrNull()?.serverErrorMessage?.constraint

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private companion object {
        const val HANDLE_KEY = "profiles_handle_key"
    }
}
