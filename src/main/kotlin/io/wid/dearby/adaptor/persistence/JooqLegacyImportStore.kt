package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAMS
import io.wid.dearby.application.legacyimport.OrganizationCandidate
import io.wid.dearby.application.legacyimport.required.LegacyImportStore
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationKind
import io.wid.dearby.domain.organization.SchoolUnit
import io.wid.dearby.domain.program.ProgramId
import org.jooq.DSLContext
import org.jooq.impl.DSL.lower
import org.jooq.impl.DSL.value
import org.springframework.stereotype.Repository

// 옛 Dearby 가져오기(#238)의 읽기. 같은 이름 찾기는 유일 색인(programs_organization_name_key · activities_program_name_key)처럼 lower(name)으로 견준다
@Repository
class JooqLegacyImportStore(private val dslContext: DSLContext) : LegacyImportStore {

    override fun findVerifiedOrganizations(): List<OrganizationCandidate> =
        dslContext.select(ORGANIZATIONS.ID, ORGANIZATIONS.NAME, ORGANIZATIONS.PARENT_ID, ORGANIZATIONS.KIND)
            .from(ORGANIZATIONS)
            .where(ORGANIZATIONS.VERIFIED)
            .and(ORGANIZATIONS.SCHOOL_UNIT.isNull.or(ORGANIZATIONS.SCHOOL_UNIT.eq(SchoolUnit.INSTITUTION.name)))
            .fetch {
                OrganizationCandidate(
                    it.value1()!!,
                    it.value2()!!,
                    it.value3(),
                    it.value4()?.let(OrganizationKind::valueOf),
                )
            }

    override fun findProgramId(organizationId: OrganizationId, name: String): ProgramId? =
        dslContext.select(PROGRAMS.ID)
            .from(PROGRAMS)
            .where(PROGRAMS.ORGANIZATION_ID.eq(organizationId))
            .and(lower(PROGRAMS.NAME).eq(lower(value(name))))
            .fetchOne(PROGRAMS.ID)

    override fun findActivityId(programId: ProgramId, name: String): ActivityId? = dslContext.select(ACTIVITIES.ID)
        .from(ACTIVITIES)
        .where(ACTIVITIES.PROGRAM_ID.eq(programId))
        .and(lower(ACTIVITIES.NAME).eq(lower(value(name))))
        .fetchOne(ACTIVITIES.ID)
}
