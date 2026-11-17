package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.FOLLOW_RECRUITMENT_NOTICES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATION_FOLLOWS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAM_FOLLOWS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAM_REGISTRATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.RECRUITMENT_ALERTS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.follow.required.FollowRecipient
import io.wid.dearby.application.follow.required.FollowRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.program.ProgramVisibility
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL.field
import org.jooq.impl.DSL.notExists
import org.jooq.impl.DSL.select
import org.jooq.impl.DSL.selectOne
import org.jooq.impl.SQLDataType
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.LocalDateTime
import java.time.OffsetDateTime

// 조직 · 시리즈 팔로우(V78, docs/api/follow.md). 모집 상태와 공개 범위의 SQL은 RecruitmentConditions · ProgramListing을 함께 쓴다
@Repository
@Suppress("TooManyFunctions") // 포트(FollowRepository)의 쿼리마다 함수 하나다
class JooqFollowRepository(private val dslContext: DSLContext) : FollowRepository {

    override fun saveOrganization(userId: UserId, organizationId: OrganizationId, at: OffsetDateTime) = insert {
        dslContext.insertInto(ORGANIZATION_FOLLOWS)
            .set(ORGANIZATION_FOLLOWS.USER_ID, userId)
            .set(ORGANIZATION_FOLLOWS.ORGANIZATION_ID, organizationId)
            .set(ORGANIZATION_FOLLOWS.CREATED_AT, at)
            .onConflictDoNothing()
            .execute()
    }

    override fun saveProgram(userId: UserId, programId: ProgramId, at: OffsetDateTime) = insert {
        dslContext.insertInto(PROGRAM_FOLLOWS)
            .set(PROGRAM_FOLLOWS.USER_ID, userId)
            .set(PROGRAM_FOLLOWS.PROGRAM_ID, programId)
            .set(PROGRAM_FOLLOWS.CREATED_AT, at)
            .onConflictDoNothing()
            .execute()
    }

    private fun insert(block: () -> Unit) {
        try {
            block()
        } catch (e: DataIntegrityViolationException) {
            when (constraintOf(e)) {
                "organization_follows_user_id_fkey", "program_follows_user_id_fkey" ->
                    throw AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found", e)

                "organization_follows_organization_id_fkey" ->
                    throw NotFoundException("조직을 찾을 수 없습니다", "Organization deleted while following")

                "program_follows_program_id_fkey" ->
                    throw NotFoundException("프로그램을 찾을 수 없습니다", "Program deleted while following")

                else -> throw e
            }
        }
    }

    override fun deleteOrganization(userId: UserId, organizationId: OrganizationId) {
        dslContext.deleteFrom(ORGANIZATION_FOLLOWS)
            .where(ORGANIZATION_FOLLOWS.USER_ID.eq(userId), ORGANIZATION_FOLLOWS.ORGANIZATION_ID.eq(organizationId))
            .execute()
    }

    override fun deleteProgram(userId: UserId, programId: ProgramId) {
        dslContext.deleteFrom(PROGRAM_FOLLOWS)
            .where(PROGRAM_FOLLOWS.USER_ID.eq(userId), PROGRAM_FOLLOWS.PROGRAM_ID.eq(programId))
            .execute()
    }

    override fun countOrganization(organizationId: OrganizationId): Int = dslContext.fetchCount(
        ORGANIZATION_FOLLOWS.join(USERS).on(USERS.ID.eq(ORGANIZATION_FOLLOWS.USER_ID)),
        ORGANIZATION_FOLLOWS.ORGANIZATION_ID.eq(organizationId).and(USERS.DELETED_AT.isNull),
    )

    override fun countProgram(programId: ProgramId): Int = dslContext.fetchCount(
        PROGRAM_FOLLOWS.join(USERS).on(USERS.ID.eq(PROGRAM_FOLLOWS.USER_ID)),
        PROGRAM_FOLLOWS.PROGRAM_ID.eq(programId).and(USERS.DELETED_AT.isNull),
    )

    override fun followsOrganization(userId: UserId, organizationId: OrganizationId): Boolean = dslContext.fetchExists(
        ORGANIZATION_FOLLOWS,
        ORGANIZATION_FOLLOWS.USER_ID.eq(userId).and(ORGANIZATION_FOLLOWS.ORGANIZATION_ID.eq(organizationId)),
    )

    override fun followsProgram(userId: UserId, programId: ProgramId): Boolean = dslContext.fetchExists(
        PROGRAM_FOLLOWS,
        PROGRAM_FOLLOWS.USER_ID.eq(userId).and(PROGRAM_FOLLOWS.PROGRAM_ID.eq(programId)),
    )

    override fun findOrganizations(userId: UserId): List<Pair<OrganizationId, OffsetDateTime>> =
        dslContext.select(ORGANIZATION_FOLLOWS.ORGANIZATION_ID, ORGANIZATION_FOLLOWS.CREATED_AT)
            .from(ORGANIZATION_FOLLOWS)
            .where(ORGANIZATION_FOLLOWS.USER_ID.eq(userId))
            .orderBy(ORGANIZATION_FOLLOWS.CREATED_AT.desc(), ORGANIZATION_FOLLOWS.ORGANIZATION_ID)
            .fetch { it.value1()!! to it.value2()!! }

    override fun findPrograms(userId: UserId): List<Pair<ProgramId, OffsetDateTime>> =
        dslContext.select(PROGRAM_FOLLOWS.PROGRAM_ID, PROGRAM_FOLLOWS.CREATED_AT)
            .from(PROGRAM_FOLLOWS)
            .where(PROGRAM_FOLLOWS.USER_ID.eq(userId))
            .orderBy(PROGRAM_FOLLOWS.CREATED_AT.desc(), PROGRAM_FOLLOWS.PROGRAM_ID)
            .fetch { it.value1()!! to it.value2()!! }

    override fun findDueActivities(now: LocalDateTime, since: LocalDateTime, limit: Int): List<ActivityId> {
        // 모집이 열린 때: 모집 시작(없으면 null이라 greatest가 건너뛴다)과 활동을 만든 때(서울 벽시계) 가운데 늦은 쪽
        val created: Field<LocalDateTime> =
            field("({0} at time zone 'Asia/Seoul')", SQLDataType.LOCALDATETIME, ACTIVITIES.CREATED_AT)
        val opened: Field<LocalDateTime> =
            field("greatest({0}, {1})", SQLDataType.LOCALDATETIME, RecruitmentConditions.start, created)
        return dslContext.select(ACTIVITIES.ID)
            .from(ACTIVITIES)
            .join(PROGRAMS).on(PROGRAMS.ID.eq(ACTIVITIES.PROGRAM_ID))
            .where(RecruitmentConditions.open(now))
            .and(ProgramListing.viewable())
            .and(opened.ge(since))
            .and(
                notExists(
                    selectOne().from(FOLLOW_RECRUITMENT_NOTICES)
                        .where(FOLLOW_RECRUITMENT_NOTICES.ACTIVITY_ID.eq(ACTIVITIES.ID)),
                ),
            )
            .orderBy(opened, ACTIVITIES.ID)
            .limit(limit)
            .fetch { it.value1()!! }
    }

    override fun markNotified(activityId: ActivityId, at: OffsetDateTime): Boolean =
        dslContext.insertInto(FOLLOW_RECRUITMENT_NOTICES)
            .set(FOLLOW_RECRUITMENT_NOTICES.ACTIVITY_ID, activityId)
            .set(FOLLOW_RECRUITMENT_NOTICES.NOTIFIED_AT, at)
            .onConflictDoNothing()
            .execute() == 1

    override fun findRecipients(activityId: ActivityId): List<FollowRecipient> {
        val program = dslContext.select(
            PROGRAMS.ID,
            PROGRAMS.ORGANIZATION_ID,
            PROGRAM_REGISTRATIONS.ORGANIZATION_ID,
            PROGRAMS.VISIBILITY,
        )
            .from(ACTIVITIES)
            .join(PROGRAMS).on(PROGRAMS.ID.eq(ACTIVITIES.PROGRAM_ID))
            .leftJoin(PROGRAM_REGISTRATIONS).on(PROGRAM_REGISTRATIONS.PROGRAM_ID.eq(PROGRAMS.ID))
            .where(ACTIVITIES.ID.eq(activityId))
            .fetchOne() ?: return emptyList()
        val programId = program.value1()!!
        val alive = USERS.DELETED_AT.isNull
        val programFollowers = dslContext.select(PROGRAM_FOLLOWS.USER_ID)
            .from(PROGRAM_FOLLOWS)
            .join(USERS).on(USERS.ID.eq(PROGRAM_FOLLOWS.USER_ID))
            .where(PROGRAM_FOLLOWS.PROGRAM_ID.eq(programId), alive, notAlerted(PROGRAM_FOLLOWS.USER_ID, activityId))
            .fetchSet { it.value1()!! }
        // 공개 시리즈만 조직 팔로워에게 간다(링크로만 여는 시리즈는 조직 페이지에 나오지 않는다). 여는 조직을 먼저 본다
        val organizations = listOfNotNull(program.value2(), program.value3()).distinct()
            .takeIf { program.value4() == ProgramVisibility.PUBLIC.name }
            .orEmpty()
        val organizationFollowers = HashMap<UserId, Pair<OrganizationId, String>>()
        if (organizations.isNotEmpty()) {
            dslContext.select(ORGANIZATION_FOLLOWS.USER_ID, ORGANIZATIONS.ID, ORGANIZATIONS.NAME)
                .from(ORGANIZATION_FOLLOWS)
                .join(ORGANIZATIONS).on(ORGANIZATIONS.ID.eq(ORGANIZATION_FOLLOWS.ORGANIZATION_ID))
                .join(USERS).on(USERS.ID.eq(ORGANIZATION_FOLLOWS.USER_ID))
                .where(
                    ORGANIZATION_FOLLOWS.ORGANIZATION_ID.`in`(organizations),
                    alive,
                    notAlerted(ORGANIZATION_FOLLOWS.USER_ID, activityId),
                )
                .fetch()
                .sortedBy { organizations.indexOf(it.value2()) }
                .forEach { organizationFollowers.putIfAbsent(it.value1()!!, it.value2()!! to it.value3()!!) }
        }
        return (programFollowers + organizationFollowers.keys).sorted().map { userId ->
            val organization = organizationFollowers[userId]
            FollowRecipient(userId, userId in programFollowers, organization?.first, organization?.second)
        }
    }

    // 그 활동에 "열리면 알림"을 건 회원이 아니다(그 회원에게는 RECRUITMENT_OPENED 하나만 간다)
    private fun notAlerted(userId: Field<UserId?>, activityId: ActivityId) = notExists(
        selectOne().from(RECRUITMENT_ALERTS)
            .where(RECRUITMENT_ALERTS.USER_ID.eq(userId), RECRUITMENT_ALERTS.ACTIVITY_ID.eq(activityId)),
    )

    override fun deleteOfUsersWithdrawnBefore(before: OffsetDateTime): Int {
        val withdrawn = select(USERS.ID).from(USERS).where(USERS.DELETED_AT.lt(before))
        return dslContext.deleteFrom(
            ORGANIZATION_FOLLOWS,
        ).where(ORGANIZATION_FOLLOWS.USER_ID.`in`(withdrawn)).execute() +
            dslContext.deleteFrom(PROGRAM_FOLLOWS).where(PROGRAM_FOLLOWS.USER_ID.`in`(withdrawn)).execute()
    }
}
