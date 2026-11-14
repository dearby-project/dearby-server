package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_PARTICIPATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.NOTIFICATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ROLES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ROLE_ASSIGNMENTS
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

    // 활동 행을 잠근 채 센다: 담기(key share)와 역할 부여(외래 키)가 이 트랜잭션이 끝날 때까지 기다린다.
    // 역할 · 역할 부여는 활동을 지우면 함께 지워지고 알림은 외래 키가 없어 지우기가 막지 않으므로 여기서 센다.
    // 알림은 외래 키가 없어 잠금이 막지 못한다: 센 뒤에 들어온 알림은 없는 활동을 가리키게 된다(화면이 404를 알린다, V47)
    // 신고는 지금 프로필만 받아 활동을 가리킬 수 없다(V6)
    override fun lockAndCountUserRecords(id: ActivityId): Map<String, Int> {
        dslContext.select(ACTIVITIES.ID).from(ACTIVITIES).where(ACTIVITIES.ID.eq(id)).forUpdate().fetch()
        return listOf(
            ACTIVITY_PARTICIPATIONS to ACTIVITY_PARTICIPATIONS.ACTIVITY_ID,
            ROLES to ROLES.ACTIVITY_ID,
            ROLE_ASSIGNMENTS to ROLE_ASSIGNMENTS.ACTIVITY_ID,
            NOTIFICATIONS to NOTIFICATIONS.ACTIVITY_ID,
        ).associate { (table, column) -> table.name to dslContext.fetchCount(table, column.eq(id)) }
            .filterValues { it > 0 }
    }
}
