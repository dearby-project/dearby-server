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
import org.jooq.impl.DSL
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 프로필(profiles)과 소셜 링크(profile_social_links)·링크(profile_links). 고칠 때 링크와 입력 종류의 소셜 링크는 지우고 다시 넣는다(몇 줄 안 된다)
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
                .set(PROFILES.JOB_PUBLIC, profile.fields.jobPublic)
                .set(PROFILES.BIO, profile.fields.bio)
                .set(PROFILES.BIO_PUBLIC, profile.fields.bioPublic)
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

    // 프로필 행을 먼저 고쳐(행 잠금) 같은 사용자의 저장이 겹쳐도 소셜 링크·링크가 섞이지 않는다.
    // 소셜 링크는 입력 종류만 지우고 다시 넣는다. 연결 종류(GitHub) 행은 연결·끊기만 쓴다
    override fun updateFields(userId: UserId, fields: ProfileFields): Boolean {
        val updated = dslContext.update(PROFILES)
            .set(PROFILES.NAME, fields.name)
            .set(PROFILES.JOB, fields.job)
            .set(PROFILES.JOB_PUBLIC, fields.jobPublic)
            .set(PROFILES.BIO, fields.bio)
            .set(PROFILES.BIO_PUBLIC, fields.bioPublic)
            .set(PROFILES.UPDATED_AT, now())
            .where(PROFILES.USER_ID.eq(userId))
            .execute() == 1
        if (updated) {
            dslContext.deleteFrom(PROFILE_SOCIAL_LINKS)
                .where(PROFILE_SOCIAL_LINKS.USER_ID.eq(userId), PROFILE_SOCIAL_LINKS.TYPE.`in`(INPUT_TYPES))
                .execute()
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

    // 한 문장으로 넣거나, 같은 계정(external_id)이 있으면 사용자 이름만 바꾼다(공개 여부는 그대로). 다른 계정이 있으면 바꾸지 않아
    // 돌려받는 행이 없다. 프로필 FK 위반은 프로필이 없는 것이다(만들지 않았거나 계정과 함께 지워졌다)
    override fun connectSocialLink(userId: UserId, socialLink: SocialLink, externalId: String): SocialLink? = try {
        dslContext.insertInto(PROFILE_SOCIAL_LINKS)
            .set(PROFILE_SOCIAL_LINKS.USER_ID, userId)
            .set(PROFILE_SOCIAL_LINKS.TYPE, socialLink.type.name)
            .set(PROFILE_SOCIAL_LINKS.USERNAME, socialLink.username)
            .set(PROFILE_SOCIAL_LINKS.EXTERNAL_ID, externalId)
            .set(PROFILE_SOCIAL_LINKS.IS_PUBLIC, socialLink.isPublic)
            .onConflict(PROFILE_SOCIAL_LINKS.USER_ID, PROFILE_SOCIAL_LINKS.TYPE)
            .doUpdate()
            .set(PROFILE_SOCIAL_LINKS.USERNAME, DSL.excluded(PROFILE_SOCIAL_LINKS.USERNAME))
            .where(PROFILE_SOCIAL_LINKS.EXTERNAL_ID.eq(DSL.excluded(PROFILE_SOCIAL_LINKS.EXTERNAL_ID)))
            .returning(PROFILE_SOCIAL_LINKS.USERNAME, PROFILE_SOCIAL_LINKS.IS_PUBLIC)
            .fetchOne()
            ?.let { SocialLink(socialLink.type, it.username!!, it.isPublic!!) }
    } catch (e: DataIntegrityViolationException) {
        if (constraintOf(e) != SOCIAL_LINK_PROFILE_FOREIGN_KEY) throw e
        throw ProfileErrors.notFound("No profile for user $userId")
    }

    override fun updateSocialLinkVisibility(userId: UserId, type: SocialLinkType, isPublic: Boolean): SocialLink? =
        dslContext.update(PROFILE_SOCIAL_LINKS)
            .set(PROFILE_SOCIAL_LINKS.IS_PUBLIC, isPublic)
            .where(PROFILE_SOCIAL_LINKS.USER_ID.eq(userId), PROFILE_SOCIAL_LINKS.TYPE.eq(type.name))
            .returning(PROFILE_SOCIAL_LINKS.USERNAME, PROFILE_SOCIAL_LINKS.IS_PUBLIC)
            .fetchOne()
            ?.let { SocialLink(type, it.username!!, it.isPublic!!) }

    override fun deleteSocialLink(userId: UserId, type: SocialLinkType): Boolean =
        dslContext.deleteFrom(PROFILE_SOCIAL_LINKS)
            .where(PROFILE_SOCIAL_LINKS.USER_ID.eq(userId), PROFILE_SOCIAL_LINKS.TYPE.eq(type.name))
            .execute() == 1

    // 입력 종류의 소셜 링크(external_id 없음)
    private fun insertSocialLinks(userId: UserId, socialLinks: List<SocialLink>) {
        socialLinks.forEach {
            dslContext.insertInto(PROFILE_SOCIAL_LINKS)
                .set(PROFILE_SOCIAL_LINKS.USER_ID, userId)
                .set(PROFILE_SOCIAL_LINKS.TYPE, it.type.name)
                .set(PROFILE_SOCIAL_LINKS.USERNAME, it.username)
                .set(PROFILE_SOCIAL_LINKS.IS_PUBLIC, it.isPublic)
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
                .set(PROFILE_LINKS.IS_PUBLIC, link.isPublic)
                .execute()
        }
    }

    private fun toProfile(record: ProfilesRecord): Profile {
        val userId = record.userId!!
        val (connectedSocialLinks, socialLinks) = dslContext.selectFrom(PROFILE_SOCIAL_LINKS)
            .where(PROFILE_SOCIAL_LINKS.USER_ID.eq(userId))
            .fetch { SocialLink(SocialLinkType.valueOf(it.type!!), it.username!!, it.isPublic!!) }
            .sortedBy { it.type }
            .partition { it.type.connected }
        val links = dslContext.selectFrom(PROFILE_LINKS)
            .where(PROFILE_LINKS.USER_ID.eq(userId))
            .orderBy(PROFILE_LINKS.POSITION)
            .fetch { ProfileLink(it.url!!, it.title, it.isPublic!!) }
        val fields = ProfileFields(
            name = record.name!!,
            job = record.job,
            jobPublic = record.jobPublic!!,
            bio = record.bio,
            bioPublic = record.bioPublic!!,
            socialLinks = socialLinks,
            links = links,
        )
        return Profile(userId, record.handle!!, fields, connectedSocialLinks, record.createdAt!!)
    }

    private fun constraintOf(e: DataIntegrityViolationException): String? = generateSequence<Throwable>(e) { it.cause }
        .filterIsInstance<PSQLException>().firstOrNull()?.serverErrorMessage?.constraint

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private companion object {
        // PostgreSQL 기본 제약 이름
        const val PRIMARY_KEY = "profiles_pkey"
        const val HANDLE_KEY = "profiles_handle_key"
        const val USER_FOREIGN_KEY = "profiles_user_id_fkey"
        const val SOCIAL_LINK_PROFILE_FOREIGN_KEY = "profile_social_links_user_id_fkey"

        // 고치기가 지우고 다시 넣는 소셜 링크 종류(사용자 이름을 입력하는 종류)
        val INPUT_TYPES = SocialLinkType.entries.filterNot { it.connected }.map { it.name }
    }
}
