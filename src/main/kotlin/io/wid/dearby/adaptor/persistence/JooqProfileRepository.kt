package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ProfilesRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILE_LINKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILE_SOCIAL_LINKS
import io.wid.dearby.application.profile.required.ProfileRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.profile.HandleProblem
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.profile.ProfileErrors
import io.wid.dearby.domain.profile.ProfileLink
import io.wid.dearby.domain.profile.SocialLink
import io.wid.dearby.domain.profile.SocialLinkKind
import io.wid.dearby.domain.profile.SocialLinkType
import org.jooq.DSLContext
import org.jooq.Field
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 프로필 집합(profiles와 소셜 링크 profile_social_links·링크 profile_links). 고칠 때 프로필 행을 바꾸고 소셜 링크·링크는
// 지우고 다시 넣는다(몇 줄 안 된다). 고치기는 모두 findForUpdate로 프로필 행을 잠근 뒤라 같은 프로필의 저장이 섞이지 않는다
@Repository
class JooqProfileRepository(private val dslContext: DSLContext) : ProfileRepository {

    override fun find(userId: UserId): Profile? =
        dslContext.selectFrom(PROFILES).where(PROFILES.USER_ID.eq(userId)).fetchOne()?.let(::toProfile)

    override fun findForUpdate(userId: UserId): Profile? =
        dslContext.selectFrom(PROFILES).where(PROFILES.USER_ID.eq(userId)).forUpdate().fetchOne()?.let(::toProfile)

    override fun findByHandle(handle: String): Profile? =
        dslContext.selectFrom(PROFILES).where(PROFILES.HANDLE.eq(handle)).fetchOne()?.let(::toProfile)

    override fun findUserIdByHandle(handle: String): UserId? =
        dslContext.select(PROFILES.USER_ID).from(PROFILES).where(PROFILES.HANDLE.eq(handle)).fetchOne()?.value1()

    // 유일 키 충돌과 사용자 FK 위반은 제약 이름으로 가린다(아래 이름들). 사용자 FK 위반은 계정이 지워진 것이다(토큰은 1분 동안 남는다)
    override fun create(profile: Profile) {
        try {
            dslContext.insertInto(PROFILES)
                .set(PROFILES.USER_ID, profile.userId)
                .set(values(profile))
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
        insertItems(profile)
    }

    // 여기서 날 수 있는 유일 키 충돌은 handle(profiles_handle_key)뿐이다: application이 확인한 뒤 다른 사람이 가져간 경우
    override fun update(profile: Profile, updatedAt: OffsetDateTime) {
        try {
            dslContext.update(PROFILES)
                .set(values(profile))
                .set(PROFILES.UPDATED_AT, updatedAt)
                .where(PROFILES.USER_ID.eq(profile.userId))
                .execute()
        } catch (_: DuplicateKeyException) {
            throw ProfileErrors.handle(HandleProblem.TAKEN, profile.handle)
        }
        dslContext.deleteFrom(PROFILE_SOCIAL_LINKS).where(PROFILE_SOCIAL_LINKS.USER_ID.eq(profile.userId)).execute()
        dslContext.deleteFrom(PROFILE_LINKS).where(PROFILE_LINKS.USER_ID.eq(profile.userId)).execute()
        insertItems(profile)
    }

    // 만들기·고치기가 함께 쓰는 프로필 행 값(사용자 id·시각 밖의 모든 칸)
    private fun values(profile: Profile): Map<Field<*>, Any?> = mapOf(
        PROFILES.HANDLE to profile.handle,
        PROFILES.NAME to profile.name,
        PROFILES.JOB to profile.job,
        PROFILES.JOB_PUBLIC to profile.jobPublic,
        PROFILES.BIO to profile.bio,
        PROFILES.BIO_PUBLIC to profile.bioPublic,
    )

    // 소셜 링크(Notion은 url, 다른 종류는 username에 값을 두고 연결 종류는 external_id와 함께)와 링크(넣은 순서가 position, 0부터)
    private fun insertItems(profile: Profile) {
        profile.socialLinks.forEach {
            val pageUrl = it.type.kind == SocialLinkKind.PAGE_URL
            dslContext.insertInto(PROFILE_SOCIAL_LINKS)
                .set(PROFILE_SOCIAL_LINKS.USER_ID, profile.userId)
                .set(PROFILE_SOCIAL_LINKS.TYPE, it.type.name)
                .set(PROFILE_SOCIAL_LINKS.USERNAME, it.value.takeUnless { pageUrl })
                .set(PROFILE_SOCIAL_LINKS.URL, it.value.takeIf { pageUrl })
                .set(PROFILE_SOCIAL_LINKS.EXTERNAL_ID, it.externalId)
                .set(PROFILE_SOCIAL_LINKS.IS_PUBLIC, it.isPublic)
                .execute()
        }
        profile.links.forEachIndexed { position, link ->
            dslContext.insertInto(PROFILE_LINKS)
                .set(PROFILE_LINKS.USER_ID, profile.userId)
                .set(PROFILE_LINKS.POSITION, position)
                .set(PROFILE_LINKS.URL, link.url)
                .set(PROFILE_LINKS.TITLE, link.title)
                .set(PROFILE_LINKS.IS_PUBLIC, link.isPublic)
                .execute()
        }
    }

    private fun toProfile(record: ProfilesRecord): Profile {
        val userId = record.userId!!
        val socialLinks = dslContext.selectFrom(PROFILE_SOCIAL_LINKS)
            .where(PROFILE_SOCIAL_LINKS.USER_ID.eq(userId))
            .fetch {
                SocialLink(
                    type = SocialLinkType.valueOf(it.type!!),
                    value = (it.url ?: it.username)!!,
                    isPublic = it.isPublic!!,
                    externalId = it.externalId,
                )
            }
            .sortedBy { it.type }
        val links = dslContext.selectFrom(PROFILE_LINKS)
            .where(PROFILE_LINKS.USER_ID.eq(userId))
            .orderBy(PROFILE_LINKS.POSITION)
            .fetch { ProfileLink(it.url!!, it.title, it.isPublic!!) }
        return Profile(
            userId = userId,
            handle = record.handle!!,
            name = record.name!!,
            job = record.job,
            jobPublic = record.jobPublic!!,
            bio = record.bio,
            bioPublic = record.bioPublic!!,
            socialLinks = socialLinks,
            links = links,
            createdAt = record.createdAt!!,
        )
    }

    private fun constraintOf(e: DataIntegrityViolationException): String? = generateSequence<Throwable>(e) { it.cause }
        .filterIsInstance<PSQLException>().firstOrNull()?.serverErrorMessage?.constraint

    // PostgreSQL 기본 제약 이름
    private companion object {
        const val PRIMARY_KEY = "profiles_pkey"
        const val HANDLE_KEY = "profiles_handle_key"
        const val USER_FOREIGN_KEY = "profiles_user_id_fkey"
    }
}
