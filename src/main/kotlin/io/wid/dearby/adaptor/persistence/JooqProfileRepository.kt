package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ProfileContactsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.ProfilesRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATION_JOBS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILE_CONTACTS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILE_CURRENT_JOBS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILE_DESIRED_JOBS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILE_LINKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILE_SOCIAL_LINKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USER_IDENTITIES
import io.wid.dearby.application.organization.required.OrganizationJobTransfer
import io.wid.dearby.application.profile.required.ProfileRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.profile.Contact
import io.wid.dearby.domain.profile.ContactType
import io.wid.dearby.domain.profile.CurrentJob
import io.wid.dearby.domain.profile.EmploymentStatus
import io.wid.dearby.domain.profile.HandleProblem
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.profile.ProfileErrors
import io.wid.dearby.domain.profile.ProfileLink
import io.wid.dearby.domain.profile.SocialLink
import io.wid.dearby.domain.profile.SocialLinkKind
import io.wid.dearby.domain.profile.SocialLinkType
import io.wid.dearby.domain.user.IdentityProvider
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

// 프로필 집합(profiles와 소셜 링크 profile_social_links·링크 profile_links·연락처 profile_contacts). 고칠 때 프로필 행을 바꾸고
// 소셜 링크·링크·연락처는 지우고 다시 넣는다(몇 줄 안 된다). 고치기는 모두 findForUpdate로 프로필 행을 잠근 뒤라 같은 프로필의 저장이 섞이지 않는다.
// 디스코드 연락처는 연결된 디스코드 계정(user_identities, 읽기만)의 사용자 이름이고 profile_contacts에는 공개 여부만 둔다(#49).
// 탈퇴한 계정의 프로필과 내용을 파기한 프로필은 찾지 않는다(LIVE, #22). 핸들 사용 중 확인만 그 행도 본다.
// 직업(#139): 현직업(profile_current_jobs)은 조직별 직업(organization_jobs, 조직 × 직무 분류의 짝)을 가리키고 그 짝은 저장할 때 없으면
// 만든다. 희망 직무(profile_desired_jobs)는 분류 id다. 현직업을 쓰기 전에 그 조직 행들을 공유 잠금으로 읽어(for share) 미확인 조직
// 합치기(OrganizationJobTransfer, 조직 행을 for update로 잠근다)와 차례를 정한다. 합치기의 짝 옮기기도 조직별 직업을 만드는 이 저장소가 한다
@Repository
class JooqProfileRepository(private val dslContext: DSLContext) :
    ProfileRepository,
    OrganizationJobTransfer {

    override fun find(userId: UserId): Profile? =
        dslContext.selectFrom(PROFILES).where(PROFILES.USER_ID.eq(userId), LIVE).fetchOne()?.let(::toProfile)

    override fun findForUpdate(userId: UserId): Profile? = dslContext.selectFrom(
        PROFILES,
    ).where(PROFILES.USER_ID.eq(userId), LIVE).forUpdate().fetchOne()?.let(::toProfile)

    override fun findByHandle(handle: String): Profile? =
        dslContext.selectFrom(PROFILES).where(PROFILES.HANDLE.eq(handle), LIVE).fetchOne()?.let(::toProfile)

    // 탈퇴한 계정의 프로필도 본다: 그 행이 핸들을 2년 쥔다(#22)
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
        val storedOrganizationIds = dslContext.select(ORGANIZATION_JOBS.ORGANIZATION_ID)
            .from(PROFILE_CURRENT_JOBS)
            .join(ORGANIZATION_JOBS).on(ORGANIZATION_JOBS.ID.eq(PROFILE_CURRENT_JOBS.ORGANIZATION_JOB_ID))
            .where(PROFILE_CURRENT_JOBS.USER_ID.eq(profile.userId))
            .fetch(ORGANIZATION_JOBS.ORGANIZATION_ID)
            .filterNotNull()
        lockOrganizations(profile, storedOrganizationIds)
        dslContext.deleteFrom(PROFILE_SOCIAL_LINKS).where(PROFILE_SOCIAL_LINKS.USER_ID.eq(profile.userId)).execute()
        dslContext.deleteFrom(PROFILE_LINKS).where(PROFILE_LINKS.USER_ID.eq(profile.userId)).execute()
        dslContext.deleteFrom(PROFILE_CONTACTS).where(PROFILE_CONTACTS.USER_ID.eq(profile.userId)).execute()
        dslContext.deleteFrom(PROFILE_CURRENT_JOBS).where(PROFILE_CURRENT_JOBS.USER_ID.eq(profile.userId)).execute()
        dslContext.deleteFrom(PROFILE_DESIRED_JOBS).where(PROFILE_DESIRED_JOBS.USER_ID.eq(profile.userId)).execute()
        insertItems(profile)
    }

    override fun findWithdrawnImageKeys(before: OffsetDateTime): List<String> =
        dslContext.select(PROFILES.IMAGE_KEY).from(PROFILES)
            .where(withdrawnBefore(before), PROFILES.IMAGE_KEY.isNotNull)
            .fetch(PROFILES.IMAGE_KEY)
            .filterNotNull()

    // 파기할 프로필(before 전에 탈퇴했고 아직 파기하지 않은 것)의 소셜 링크·링크·연락처 행을 지우고 프로필 행의 내용(사진 키 포함)을 비운다.
    // 저장소의 사진 파일은 ProfileService가 그 전에 findWithdrawnImageKeys로 찾아 지울 대기열에 넣는다(#167)
    // 딸린 행을 먼저 지운다(프로필 행에 파기 시각을 찍으면 대상에서 빠진다). 한 트랜잭션은 ProfileService가 연다
    override fun destroyWithdrawnBefore(before: OffsetDateTime, at: OffsetDateTime): Int {
        val targets = DSL.select(PROFILES.USER_ID).from(PROFILES).where(withdrawnBefore(before))
        dslContext.deleteFrom(PROFILE_SOCIAL_LINKS).where(PROFILE_SOCIAL_LINKS.USER_ID.`in`(targets)).execute()
        dslContext.deleteFrom(PROFILE_LINKS).where(PROFILE_LINKS.USER_ID.`in`(targets)).execute()
        dslContext.deleteFrom(PROFILE_CONTACTS).where(PROFILE_CONTACTS.USER_ID.`in`(targets)).execute()
        dslContext.deleteFrom(PROFILE_CURRENT_JOBS).where(PROFILE_CURRENT_JOBS.USER_ID.`in`(targets)).execute()
        dslContext.deleteFrom(PROFILE_DESIRED_JOBS).where(PROFILE_DESIRED_JOBS.USER_ID.`in`(targets)).execute()
        return dslContext.update(PROFILES)
            .setNull(PROFILES.NAME)
            .setNull(PROFILES.REAL_NAME)
            .setNull(PROFILES.JOB)
            .setNull(PROFILES.EMPLOYMENT_STATUS)
            .setNull(PROFILES.BIO)
            .set(PROFILES.JOB_SEEKING, false)
            .set(PROFILES.JOB_PUBLIC, false)
            .set(PROFILES.BIO_PUBLIC, false)
            .setNull(PROFILES.IMAGE_KEY)
            .set(PROFILES.DELETED_AT, at)
            .where(PROFILES.USER_ID.`in`(targets))
            .execute()
    }

    // 아직 내용을 파기하지 않았고 before 전에 탈퇴한 계정의 프로필
    private fun withdrawnBefore(before: OffsetDateTime) = PROFILES.DELETED_AT.isNull.and(
        PROFILES.USER_ID.`in`(DSL.select(USERS.ID).from(USERS).where(USERS.DELETED_AT.lt(before))),
    )

    // source의 짝(s)과 같은 분류(분류 없음끼리 포함)의 target 짝(t)이 있는 경우를 먼저 정리하고 나머지 짝은 target으로 옮긴다.
    // 순서: 둘 다 고른 사람의 source 쪽 현직업 지우기 → 남은 현직업을 t로 → s 지우기 → 나머지 s를 target으로.
    // 현직업 행의 직급(#227)은 행과 함께 간다: 둘 다 고른 사람은 target 쪽 행의 직급이 남는다
    override fun transfer(sourceId: OrganizationId, targetId: OrganizationId) {
        val s = ORGANIZATION_JOBS.`as`("s")
        val t = ORGANIZATION_JOBS.`as`("t")
        val twins = s.ORGANIZATION_ID.eq(sourceId)
            .and(t.ORGANIZATION_ID.eq(targetId))
            .and(t.JOB_CATEGORY_ID.isNotDistinctFrom(s.JOB_CATEGORY_ID))
        val current = PROFILE_CURRENT_JOBS
        val other = PROFILE_CURRENT_JOBS.`as`("other")
        dslContext.deleteFrom(current)
            .using(s, t)
            .where(
                current.ORGANIZATION_JOB_ID.eq(s.ID),
                twins,
                DSL.exists(
                    DSL.selectOne().from(
                        other,
                    ).where(other.USER_ID.eq(current.USER_ID), other.ORGANIZATION_JOB_ID.eq(t.ID)),
                ),
            )
            .execute()
        dslContext.update(current)
            .set(current.ORGANIZATION_JOB_ID, t.ID)
            .from(s, t)
            .where(current.ORGANIZATION_JOB_ID.eq(s.ID), twins)
            .execute()
        dslContext.deleteFrom(s).using(t).where(twins).execute()
        dslContext.update(ORGANIZATION_JOBS)
            .set(ORGANIZATION_JOBS.ORGANIZATION_ID, targetId)
            .where(ORGANIZATION_JOBS.ORGANIZATION_ID.eq(sourceId))
            .execute()
    }

    // 만들기·고치기가 함께 쓰는 프로필 행 값(사용자 id·시각 밖의 모든 칸). 자유 글 직업(job)은 쓰지 않는다(V28이 비웠다, #139)
    private fun values(profile: Profile): Map<Field<*>, Any?> = mapOf(
        PROFILES.HANDLE to profile.handle,
        PROFILES.NAME to profile.name,
        PROFILES.REAL_NAME to profile.realName,
        PROFILES.EMPLOYMENT_STATUS to profile.employmentStatus?.name,
        PROFILES.JOB_SEEKING to profile.jobSeeking,
        PROFILES.JOB_PUBLIC to profile.jobPublic,
        PROFILES.BIO to profile.bio,
        PROFILES.BIO_PUBLIC to profile.bioPublic,
        PROFILES.IMAGE_KEY to profile.imageKey,
    )

    // 소셜 링크(Notion은 url, 다른 종류는 username에 값을 두고 연결 종류는 external_id와 함께), 링크(넣은 순서가 position, 0부터),
    // 연락처(연결 종류인 디스코드는 값을 비우고 그 계정 id와 공개 여부만 둔다. 인증 여부는 이메일·전화만 참일 수 있다, #163·#164), 현직업(고른 순서가 position), 희망 직무(고른 순서)
    private fun insertItems(profile: Profile) {
        lockOrganizations(profile, emptyList())
        insertJobs(profile)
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
        profile.contacts.forEach {
            dslContext.insertInto(PROFILE_CONTACTS)
                .set(PROFILE_CONTACTS.USER_ID, profile.userId)
                .set(PROFILE_CONTACTS.TYPE, it.type.name)
                .set(PROFILE_CONTACTS.VALUE, it.value.takeUnless { _ -> it.type.connected })
                .set(PROFILE_CONTACTS.EXTERNAL_ID, it.externalId)
                .set(PROFILE_CONTACTS.IS_PUBLIC, it.isPublic)
                .set(PROFILE_CONTACTS.IS_VERIFIED, it.isVerified)
                .execute()
        }
    }

    // 현직업을 지우고 다시 쓰기 전에 옛 현직업과 새 현직업의 조직 행을 id 순으로 공유 잠금(for share)한다. 미확인 조직 합치기도 두 조직을
    // id 순으로 for update로 잠그므로(OrganizationService.merge) 둘이 차례로 처리되고 교착하지 않는다. 새 현직업의 조직이 없으면
    // 그 사이 합쳐지거나 지워진 것이라 400이다
    private fun lockOrganizations(profile: Profile, storedOrganizationIds: List<OrganizationId>) {
        val organizationIds = profile.currentJobs.map { it.organizationId }.distinct()
        val lockIds = (organizationIds + storedOrganizationIds).distinct()
        if (lockIds.isEmpty()) return
        val locked = dslContext.select(ORGANIZATIONS.ID).from(ORGANIZATIONS)
            .where(ORGANIZATIONS.ID.`in`(lockIds))
            .orderBy(ORGANIZATIONS.ID)
            .forShare()
            .fetch(ORGANIZATIONS.ID)
        if (!locked.containsAll(organizationIds)) {
            throw InvalidInputException("조직을 찾을 수 없습니다", "Organization vanished in $organizationIds")
        }
    }

    // 조직별 직업을 찾거나 만든 뒤(on conflict do nothing) 현직업(고른 직급과 함께, #227)을 넣고 희망 직무를 넣는다.
    // 조직 행은 lockOrganizations가 먼저 잠갔다
    private fun insertJobs(profile: Profile) {
        profile.currentJobs.forEachIndexed { position, job ->
            dslContext.insertInto(PROFILE_CURRENT_JOBS)
                .set(PROFILE_CURRENT_JOBS.USER_ID, profile.userId)
                .set(PROFILE_CURRENT_JOBS.POSITION, position)
                .set(PROFILE_CURRENT_JOBS.ORGANIZATION_JOB_ID, organizationJobId(job))
                .set(PROFILE_CURRENT_JOBS.RANK_CATEGORY_ID, job.rankCategoryId)
                .execute()
        }
        profile.desiredJobs.forEachIndexed { position, jobCategoryId ->
            dslContext.insertInto(PROFILE_DESIRED_JOBS)
                .set(PROFILE_DESIRED_JOBS.USER_ID, profile.userId)
                .set(PROFILE_DESIRED_JOBS.POSITION, position)
                .set(PROFILE_DESIRED_JOBS.JOB_CATEGORY_ID, jobCategoryId)
                .execute()
        }
    }

    // 조직별 직업(조직 × 분류의 짝) id. 없으면 만든다. 짝의 유일 키(분류 없음끼리도 같다고 본다) 충돌은 이미 있는 것이라 넣지 않는다
    private fun organizationJobId(job: CurrentJob): UUID {
        val pair = ORGANIZATION_JOBS.ORGANIZATION_ID.eq(job.organizationId)
            .and(ORGANIZATION_JOBS.JOB_CATEGORY_ID.isNotDistinctFrom(job.jobCategoryId))
        dslContext.insertInto(ORGANIZATION_JOBS)
            .set(ORGANIZATION_JOBS.ID, UUID.randomUUID())
            .set(ORGANIZATION_JOBS.ORGANIZATION_ID, job.organizationId)
            .set(ORGANIZATION_JOBS.JOB_CATEGORY_ID, job.jobCategoryId)
            .onConflictDoNothing()
            .execute()
        return dslContext.select(
            ORGANIZATION_JOBS.ID,
        ).from(ORGANIZATION_JOBS).where(pair).fetchSingle(ORGANIZATION_JOBS.ID)!!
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
        val storedContacts = dslContext.selectFrom(PROFILE_CONTACTS)
            .where(PROFILE_CONTACTS.USER_ID.eq(userId))
            .fetch()
            .associateBy { ContactType.valueOf(it.type!!) }
        val enteredContacts = storedContacts.filterKeys { !it.connected }
            .map { (type, row) -> Contact(type, row.value!!, row.isPublic!!, externalId = null, row.isVerified!!) }
        val currentJobs = dslContext.select(
            ORGANIZATION_JOBS.ORGANIZATION_ID,
            ORGANIZATION_JOBS.JOB_CATEGORY_ID,
            PROFILE_CURRENT_JOBS.RANK_CATEGORY_ID,
        )
            .from(PROFILE_CURRENT_JOBS)
            .join(ORGANIZATION_JOBS).on(ORGANIZATION_JOBS.ID.eq(PROFILE_CURRENT_JOBS.ORGANIZATION_JOB_ID))
            .where(PROFILE_CURRENT_JOBS.USER_ID.eq(userId))
            .orderBy(PROFILE_CURRENT_JOBS.POSITION)
            .fetch { CurrentJob(it.value1()!!, it.value2(), it.value3()) }
        val desiredJobs = dslContext.select(PROFILE_DESIRED_JOBS.JOB_CATEGORY_ID)
            .from(PROFILE_DESIRED_JOBS)
            .where(PROFILE_DESIRED_JOBS.USER_ID.eq(userId))
            .orderBy(PROFILE_DESIRED_JOBS.POSITION)
            .fetch { it.value1()!! }
        val jobSeeking = record.jobSeeking!!
        val hasJob = record.employmentStatus != null || currentJobs.isNotEmpty() || desiredJobs.isNotEmpty() ||
            jobSeeking
        return Profile(
            userId = userId,
            handle = record.handle!!,
            name = record.name!!,
            realName = record.realName,
            employmentStatus = record.employmentStatus?.let(EmploymentStatus::valueOf),
            currentJobs = currentJobs,
            desiredJobs = desiredJobs,
            jobSeeking = jobSeeking,
            // 직업이 비었는데 공개가 켜진 행(옛 서버로 되돌린 동안 자유 글로 켠 것)은 끈 것으로 읽는다(Profile의 불변식)
            jobPublic = record.jobPublic!! && hasJob,
            bio = record.bio,
            bioPublic = record.bioPublic!!,
            socialLinks = socialLinks,
            links = links(userId),
            contacts = (enteredContacts + listOfNotNull(discordContact(userId, storedContacts[ContactType.DISCORD])))
                .sortedBy { it.type },
            createdAt = record.createdAt!!,
            imageKey = record.imageKey,
        )
    }

    // 링크(넣은 순서)
    private fun links(userId: UserId): List<ProfileLink> = dslContext.selectFrom(PROFILE_LINKS)
        .where(PROFILE_LINKS.USER_ID.eq(userId))
        .orderBy(PROFILE_LINKS.POSITION)
        .fetch { ProfileLink(it.url!!, it.title, it.isPublic!!) }

    // 연결된 디스코드 계정의 사용자 이름(V11 전에 연결해 아직 받지 못했으면 없다). 공개 여부는 저장한 행이 지금 연결된 계정(같은 id)의 것일 때만
    // 따른다: 연결을 끊고 다른 계정을 연결하면 새 항목이라 비공개로 시작한다(#33)
    private fun discordContact(userId: UserId, stored: ProfileContactsRecord?): Contact? {
        val identity = dslContext.select(USER_IDENTITIES.SUBJECT, USER_IDENTITIES.USERNAME)
            .from(USER_IDENTITIES)
            .where(
                USER_IDENTITIES.USER_ID.eq(userId),
                USER_IDENTITIES.PROVIDER.eq(IdentityProvider.DISCORD.name),
                USER_IDENTITIES.DELETED_AT.isNull,
            )
            .fetchOne() ?: return null
        val subject = identity.value1()!!
        val username = identity.value2() ?: return null
        val isPublic = stored != null && stored.externalId == subject && stored.isPublic!!
        return Contact(ContactType.DISCORD, username, isPublic, externalId = subject)
    }

    private fun constraintOf(e: DataIntegrityViolationException): String? = generateSequence<Throwable>(e) { it.cause }
        .filterIsInstance<PSQLException>().firstOrNull()?.serverErrorMessage?.constraint

    // PostgreSQL 기본 제약 이름
    private companion object {
        const val PRIMARY_KEY = "profiles_pkey"
        const val HANDLE_KEY = "profiles_handle_key"
        const val USER_FOREIGN_KEY = "profiles_user_id_fkey"

        // 보이는 프로필: 내용을 파기하지 않았고 주인이 탈퇴하지 않았다(#22). 탈퇴는 users에만 찍혀 users를 읽기만 한다
        val LIVE: Condition = PROFILES.DELETED_AT.isNull.and(
            DSL.notExists(DSL.selectOne().from(USERS).where(USERS.ID.eq(PROFILES.USER_ID), USERS.DELETED_AT.isNotNull)),
        )
    }
}
