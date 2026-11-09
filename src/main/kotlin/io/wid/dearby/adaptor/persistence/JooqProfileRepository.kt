package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ProfilesRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILE_LINKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILE_SOCIAL_LINKS
import io.wid.dearby.application.profile.ProfileErrors
import io.wid.dearby.application.profile.required.ProfileRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.profile.HandleProblem
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.profile.ProfileFields
import io.wid.dearby.domain.profile.ProfileLink
import io.wid.dearby.domain.profile.SocialLink
import io.wid.dearby.domain.profile.SocialLinkType
import org.jooq.DSLContext
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 프로필(profiles)과 소셜 링크(profile_social_links)·링크(profile_links). 둘 다 고칠 때 지우고 다시 넣는다(몇 줄 안 된다)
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

    // 유일 키 충돌과 사용자 FK 위반은 제약 이름으로 가린다(아래 이름들). 사용자 FK 위반은 계정이 지워진 것이다(토큰은 1분 동안 남는다)
    override fun create(profile: Profile) {
        try {
            dslContext.insertInto(PROFILES)
                .set(PROFILES.USER_ID, profile.userId)
                .set(PROFILES.HANDLE, profile.handle)
                .set(PROFILES.NAME, profile.fields.name)
                .set(PROFILES.JOB, profile.fields.job)
                .set(PROFILES.BIO, profile.fields.bio)
                .set(PROFILES.CREATED_AT, profile.createdAt)
                .set(PROFILES.UPDATED_AT, profile.createdAt)
                .execute()
        } catch (e: DataIntegrityViolationException) {
            throw when (constraintOf(e)) {
                HANDLE_KEY -> ProfileErrors.handle(HandleProblem.TAKEN, profile.handle)

                PRIMARY_KEY -> ProfileErrors.alreadyExists(profile.userId)

                USER_FOREIGN_KEY ->
                    AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: ${profile.userId}", e)

                else -> e
            }
        }
        insertSocialLinks(profile.userId, profile.fields.socialLinks)
        insertLinks(profile.userId, profile.fields.links)
    }

    // 프로필 행을 먼저 고쳐(행 잠금) 같은 사용자의 저장이 겹쳐도 소셜 링크·링크가 섞이지 않는다
    override fun updateFields(userId: UserId, fields: ProfileFields): Boolean {
        val updated = dslContext.update(PROFILES)
            .set(PROFILES.NAME, fields.name)
            .set(PROFILES.JOB, fields.job)
            .set(PROFILES.BIO, fields.bio)
            .set(PROFILES.UPDATED_AT, now())
            .where(PROFILES.USER_ID.eq(userId))
            .execute() == 1
        if (updated) {
            dslContext.deleteFrom(PROFILE_SOCIAL_LINKS).where(PROFILE_SOCIAL_LINKS.USER_ID.eq(userId)).execute()
            insertSocialLinks(userId, fields.socialLinks)
            dslContext.deleteFrom(PROFILE_LINKS).where(PROFILE_LINKS.USER_ID.eq(userId)).execute()
            insertLinks(userId, fields.links)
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

    // 링크는 넣은 순서가 position(0부터)이다
    private fun insertLinks(userId: UserId, links: List<ProfileLink>) {
        links.forEachIndexed { position, link ->
            dslContext.insertInto(PROFILE_LINKS)
                .set(PROFILE_LINKS.USER_ID, userId)
                .set(PROFILE_LINKS.POSITION, position)
                .set(PROFILE_LINKS.URL, link.url)
                .set(PROFILE_LINKS.TITLE, link.title)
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
        val links = dslContext.selectFrom(PROFILE_LINKS)
            .where(PROFILE_LINKS.USER_ID.eq(userId))
            .orderBy(PROFILE_LINKS.POSITION)
            .fetch { ProfileLink(it.url!!, it.title) }
        val fields = ProfileFields(record.name!!, record.job, record.bio, socialLinks, links)
        return Profile(userId, record.handle!!, fields, record.createdAt!!)
    }

    private fun constraintOf(e: DataIntegrityViolationException): String? = generateSequence<Throwable>(e) { it.cause }
        .filterIsInstance<PSQLException>().firstOrNull()?.serverErrorMessage?.constraint

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    // PostgreSQL 기본 제약 이름
    private companion object {
        const val PRIMARY_KEY = "profiles_pkey"
        const val HANDLE_KEY = "profiles_handle_key"
        const val USER_FOREIGN_KEY = "profiles_user_id_fkey"
    }
}
