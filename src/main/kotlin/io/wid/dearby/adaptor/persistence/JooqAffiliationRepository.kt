package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ClubRequestsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.OrganizationAffiliationsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_PARTICIPATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.CLUB_REQUESTS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATION_AFFILIATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAM_REGISTRATIONS
import io.wid.dearby.application.affiliation.required.AffiliationRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.affiliation.Affiliation
import io.wid.dearby.domain.affiliation.ClubRequest
import io.wid.dearby.domain.affiliation.ClubRequestStatus
import io.wid.dearby.domain.affiliation.ProgramRegistration
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramId
import org.jooq.DSLContext
import org.jooq.impl.DSL.name
import org.jooq.impl.DSL.noCondition
import org.jooq.impl.DSL.select
import org.jooq.impl.SQLDataType
import org.springframework.stereotype.Repository
import java.util.UUID

// 소속 · 활동 등록 · 동아리 등록 요청
@Repository
@Suppress("TooManyFunctions") // 표 셋의 읽기 · 쓰기다
class JooqAffiliationRepository(private val dslContext: DSLContext) : AffiliationRepository {

    override fun findAffiliations(userId: UserId): List<Affiliation> = dslContext.selectFrom(ORGANIZATION_AFFILIATIONS)
        .where(ORGANIZATION_AFFILIATIONS.USER_ID.eq(userId))
        .orderBy(ORGANIZATION_AFFILIATIONS.CREATED_AT)
        .fetch { it.toAffiliation() }

    override fun findAffiliation(userId: UserId, organizationId: OrganizationId): Affiliation? =
        dslContext.selectFrom(ORGANIZATION_AFFILIATIONS)
            .where(
                ORGANIZATION_AFFILIATIONS.USER_ID.eq(userId),
                ORGANIZATION_AFFILIATIONS.ORGANIZATION_ID.eq(organizationId),
            )
            .fetchOne { it.toAffiliation() }

    override fun saveAffiliation(affiliation: Affiliation) {
        dslContext.insertInto(ORGANIZATION_AFFILIATIONS)
            .set(ORGANIZATION_AFFILIATIONS.ID, affiliation.id)
            .set(ORGANIZATION_AFFILIATIONS.USER_ID, affiliation.userId)
            .set(ORGANIZATION_AFFILIATIONS.ORGANIZATION_ID, affiliation.organizationId)
            .set(ORGANIZATION_AFFILIATIONS.EMAIL_DOMAIN, affiliation.emailDomain)
            .set(ORGANIZATION_AFFILIATIONS.VERIFIED_AT, affiliation.verifiedAt)
            .set(ORGANIZATION_AFFILIATIONS.EXPIRES_AT, affiliation.expiresAt)
            .set(ORGANIZATION_AFFILIATIONS.CREATED_AT, affiliation.verifiedAt)
            .onConflict(ORGANIZATION_AFFILIATIONS.USER_ID, ORGANIZATION_AFFILIATIONS.ORGANIZATION_ID)
            .doUpdate()
            .set(ORGANIZATION_AFFILIATIONS.EMAIL_DOMAIN, affiliation.emailDomain)
            .set(ORGANIZATION_AFFILIATIONS.VERIFIED_AT, affiliation.verifiedAt)
            .set(ORGANIZATION_AFFILIATIONS.EXPIRES_AT, affiliation.expiresAt)
            .execute()
    }

    override fun deleteAffiliation(userId: UserId, id: UUID): Boolean = dslContext.deleteFrom(ORGANIZATION_AFFILIATIONS)
        .where(ORGANIZATION_AFFILIATIONS.USER_ID.eq(userId), ORGANIZATION_AFFILIATIONS.ID.eq(id))
        .execute() == 1

    override fun findRegistration(programId: ProgramId): ProgramRegistration? =
        dslContext.selectFrom(PROGRAM_REGISTRATIONS)
            .where(PROGRAM_REGISTRATIONS.PROGRAM_ID.eq(programId))
            .fetchOne { ProgramRegistration(it.programId!!, it.organizationId!!, it.registeredBy, it.registeredAt!!) }

    override fun saveRegistration(registration: ProgramRegistration) {
        dslContext.insertInto(PROGRAM_REGISTRATIONS)
            .set(PROGRAM_REGISTRATIONS.PROGRAM_ID, registration.programId)
            .set(PROGRAM_REGISTRATIONS.ORGANIZATION_ID, registration.organizationId)
            .set(PROGRAM_REGISTRATIONS.REGISTERED_BY, registration.registeredBy)
            .set(PROGRAM_REGISTRATIONS.REGISTERED_AT, registration.registeredAt)
            .onConflict(PROGRAM_REGISTRATIONS.PROGRAM_ID)
            .doUpdate()
            .set(PROGRAM_REGISTRATIONS.ORGANIZATION_ID, registration.organizationId)
            .set(PROGRAM_REGISTRATIONS.REGISTERED_BY, registration.registeredBy)
            .set(PROGRAM_REGISTRATIONS.REGISTERED_AT, registration.registeredAt)
            .execute()
    }

    override fun deleteRegistration(programId: ProgramId): Boolean = dslContext.deleteFrom(PROGRAM_REGISTRATIONS)
        .where(PROGRAM_REGISTRATIONS.PROGRAM_ID.eq(programId))
        .execute() == 1

    // 하위 조직까지 재귀로 모은다(트리 깊이는 몇 단계뿐이다)
    override fun findRegisteredPrograms(organizationId: OrganizationId): List<ProgramId> {
        val tree = name("tree")
        val treeId = org.jooq.impl.DSL.field(name("tree", "id"), SQLDataType.UUID)
        return dslContext.withRecursive(tree, name("id")).`as`(
            select(ORGANIZATIONS.ID).from(ORGANIZATIONS).where(ORGANIZATIONS.ID.eq(organizationId))
                .unionAll(
                    select(ORGANIZATIONS.ID).from(ORGANIZATIONS)
                        .join(org.jooq.impl.DSL.table(tree)).on(ORGANIZATIONS.PARENT_ID.eq(treeId)),
                ),
        )
            .select(PROGRAM_REGISTRATIONS.PROGRAM_ID)
            .from(PROGRAM_REGISTRATIONS)
            .where(PROGRAM_REGISTRATIONS.ORGANIZATION_ID.`in`(select(treeId).from(org.jooq.impl.DSL.table(tree))))
            .orderBy(PROGRAM_REGISTRATIONS.REGISTERED_AT, PROGRAM_REGISTRATIONS.PROGRAM_ID)
            .fetch { it.value1()!! }
    }

    override fun hasParticipations(programId: ProgramId): Boolean = dslContext.fetchExists(
        ACTIVITY_PARTICIPATIONS.join(ACTIVITIES).on(ACTIVITIES.ID.eq(ACTIVITY_PARTICIPATIONS.ACTIVITY_ID)),
        ACTIVITIES.PROGRAM_ID.eq(programId),
    )

    override fun hasChildren(organizationId: OrganizationId): Boolean =
        dslContext.fetchExists(ORGANIZATIONS, ORGANIZATIONS.PARENT_ID.eq(organizationId))

    override fun findClubRequest(id: UUID, forUpdate: Boolean): ClubRequest? {
        val query = dslContext.selectFrom(CLUB_REQUESTS).where(CLUB_REQUESTS.ID.eq(id))
        return (if (forUpdate) query.forUpdate().fetchOne() else query.fetchOne())?.toRequest()
    }

    override fun findClubRequests(userId: UserId?, status: ClubRequestStatus?): List<ClubRequest> =
        dslContext.selectFrom(CLUB_REQUESTS)
            .where(
                userId?.let { CLUB_REQUESTS.USER_ID.eq(it) } ?: noCondition(),
                status?.let { CLUB_REQUESTS.STATUS.eq(it.name) } ?: noCondition(),
            )
            .orderBy(CLUB_REQUESTS.CREATED_AT.desc(), CLUB_REQUESTS.ID)
            .limit(MAX_REQUESTS)
            .fetch { it.toRequest() }

    override fun saveClubRequest(request: ClubRequest) {
        val record = dslContext.newRecord(CLUB_REQUESTS).apply {
            id = request.id
            userId = request.userId
            name = request.name
            description = request.description
            officialUrl = request.officialUrl
            parentOrganizationId = request.parentOrganizationId
            status = request.status.name
            organizationId = request.organizationId
            reason = request.reason
            decidedBy = request.decidedBy
            decidedAt = request.decidedAt
            createdAt = request.createdAt
        }
        dslContext.insertInto(CLUB_REQUESTS).set(record).onConflict(CLUB_REQUESTS.ID).doUpdate().set(record).execute()
    }

    override fun findApprovedClubs(userId: UserId): Set<OrganizationId> =
        dslContext.select(CLUB_REQUESTS.ORGANIZATION_ID).from(CLUB_REQUESTS)
            .where(CLUB_REQUESTS.USER_ID.eq(userId), CLUB_REQUESTS.STATUS.eq(ClubRequestStatus.APPROVED.name))
            .fetch { it.value1() }
            .filterNotNull()
            .toSet()

    private fun OrganizationAffiliationsRecord.toAffiliation() =
        Affiliation(id!!, userId!!, organizationId!!, emailDomain!!, verifiedAt!!, expiresAt!!)

    private fun ClubRequestsRecord.toRequest() = ClubRequest(
        id!!, userId!!, name!!, description, officialUrl!!, parentOrganizationId,
        ClubRequestStatus.valueOf(status!!), organizationId, reason, decidedBy, decidedAt, createdAt!!,
    )

    private companion object {
        const val MAX_REQUESTS = 500
    }
}
