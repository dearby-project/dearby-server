package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATION_DESIGNATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATION_IDENTIFIERS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATION_JOBS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILE_CURRENT_JOBS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ROLES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ROLE_ASSIGNMENTS
import io.wid.dearby.application.organization.importing.ImportSnapshot
import io.wid.dearby.application.organization.required.OrganizationImportStore
import io.wid.dearby.domain.organization.OrganizationDesignation
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationIdentifier
import io.wid.dearby.domain.organization.OrganizationIdentifierSource
import io.wid.dearby.domain.organization.OrganizationKind
import io.wid.dearby.domain.organization.SchoolUnit
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.impl.DSL.row
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper

// 조직 가져오기(#176)의 저장. 스냅샷은 organizations.import_snapshot(jsonb)에 칸 이름 그대로 둔다(V38)
@Repository
class JooqOrganizationImportStore(private val dslContext: DSLContext, private val jsonMapper: JsonMapper) :
    OrganizationImportStore {

    override fun findIdByIdentifiers(identifiers: List<OrganizationIdentifier>): OrganizationId? {
        val found = dslContext.select(
            ORGANIZATION_IDENTIFIERS.SOURCE,
            ORGANIZATION_IDENTIFIERS.VALUE,
            ORGANIZATION_IDENTIFIERS.ORGANIZATION_ID,
        )
            .from(ORGANIZATION_IDENTIFIERS)
            .where(
                row(ORGANIZATION_IDENTIFIERS.SOURCE, ORGANIZATION_IDENTIFIERS.VALUE)
                    .`in`(identifiers.map { row(it.source.name, it.value) }),
            )
            .fetch()
            .associate { (source, value, id) -> (source!! to value!!) to id!! }
        return identifiers.firstNotNullOfOrNull { found[it.source.name to it.value] }
    }

    override fun findSnapshot(id: OrganizationId): ImportSnapshot? = dslContext.select(ORGANIZATIONS.IMPORT_SNAPSHOT)
        .from(ORGANIZATIONS)
        .where(ORGANIZATIONS.ID.eq(id))
        .fetchOne(ORGANIZATIONS.IMPORT_SNAPSHOT)
        ?.let { snapshot ->
            jsonMapper.readTree(snapshot.data()).properties().associate { (key, value) ->
                key to
                    value.asString()
            }
        }

    override fun saveSnapshot(id: OrganizationId, snapshot: ImportSnapshot) {
        dslContext.update(ORGANIZATIONS)
            .set(ORGANIZATIONS.IMPORT_SNAPSHOT, JSONB.valueOf(jsonMapper.writeValueAsString(snapshot)))
            .where(ORGANIZATIONS.ID.eq(id))
            .execute()
    }

    // 기본 키(조직 × 출처)와 유일 키(출처 × 값) 어느 쪽에 걸려도 넣지 않는다
    override fun addIdentifierIfFree(id: OrganizationId, identifier: OrganizationIdentifier): Boolean =
        dslContext.insertInto(ORGANIZATION_IDENTIFIERS)
            .set(ORGANIZATION_IDENTIFIERS.ORGANIZATION_ID, id)
            .set(ORGANIZATION_IDENTIFIERS.SOURCE, identifier.source.name)
            .set(ORGANIZATION_IDENTIFIERS.VALUE, identifier.value)
            .onConflictDoNothing()
            .execute() == 1

    override fun upsertDesignation(id: OrganizationId, designation: OrganizationDesignation) {
        dslContext.insertInto(ORGANIZATION_DESIGNATIONS)
            .set(ORGANIZATION_DESIGNATIONS.ORGANIZATION_ID, id)
            .set(ORGANIZATION_DESIGNATIONS.KIND, designation.kind.name)
            .set(ORGANIZATION_DESIGNATIONS.YEAR, designation.year.toShort())
            .set(ORGANIZATION_DESIGNATIONS.SOURCE_URL, designation.sourceUrl)
            .onConflict(
                ORGANIZATION_DESIGNATIONS.ORGANIZATION_ID,
                ORGANIZATION_DESIGNATIONS.KIND,
                ORGANIZATION_DESIGNATIONS.YEAR,
            )
            .doUpdate()
            .set(ORGANIZATION_DESIGNATIONS.SOURCE_URL, designation.sourceUrl)
            .where(ORGANIZATION_DESIGNATIONS.SOURCE_URL.isDistinctFrom(designation.sourceUrl))
            .execute()
    }

    override fun findIdentifierValues(source: OrganizationIdentifierSource): Set<String> =
        dslContext.select(ORGANIZATION_IDENTIFIERS.VALUE)
            .from(ORGANIZATION_IDENTIFIERS)
            .where(ORGANIZATION_IDENTIFIERS.SOURCE.eq(source.name))
            .fetchSet(ORGANIZATION_IDENTIFIERS.VALUE)
            .filterNotNullTo(HashSet())

    // 가져온 학교만 본다(사람이 종류를 잘못 고른 조직 이름으로 기관이 빠지지 않게)
    override fun findSchoolNames(): Set<String> = dslContext.select(ORGANIZATIONS.NAME)
        .from(ORGANIZATIONS)
        .where(ORGANIZATIONS.VERIFIED.isTrue)
        .and(ORGANIZATIONS.IMPORT_SNAPSHOT.isNotNull)
        .and(ORGANIZATIONS.KIND.eq(OrganizationKind.SCHOOL.name))
        .and(ORGANIZATIONS.SCHOOL_UNIT.isNull.or(ORGANIZATIONS.SCHOOL_UNIT.eq(SchoolUnit.INSTITUTION.name)))
        .fetchSet(ORGANIZATIONS.NAME)
        .filterNotNullTo(HashSet())

    override fun findChildIds(id: OrganizationId): List<OrganizationId> = dslContext.select(ORGANIZATIONS.ID)
        .from(ORGANIZATIONS)
        .where(ORGANIZATIONS.PARENT_ID.eq(id))
        .fetch(ORGANIZATIONS.ID)
        .filterNotNull()

    // 현직업은 조직별 직업을 거쳐 조직을 가리킨다
    override fun countReferences(id: OrganizationId): Map<String, Int> = mapOf(
        "programs" to dslContext.fetchCount(PROGRAMS, PROGRAMS.ORGANIZATION_ID.eq(id)),
        "currentJobs" to dslContext.fetchCount(
            PROFILE_CURRENT_JOBS.join(
                ORGANIZATION_JOBS,
            ).on(ORGANIZATION_JOBS.ID.eq(PROFILE_CURRENT_JOBS.ORGANIZATION_JOB_ID)),
            ORGANIZATION_JOBS.ORGANIZATION_ID.eq(id),
        ),
        "roles" to dslContext.fetchCount(ROLES, ROLES.ORGANIZATION_ID.eq(id)),
        "roleAssignments" to dslContext.fetchCount(ROLE_ASSIGNMENTS, ROLE_ASSIGNMENTS.ORGANIZATION_ID.eq(id)),
    ).filterValues { it > 0 }
}
