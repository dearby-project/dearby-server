package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATION_DESIGNATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATION_IDENTIFIERS
import io.wid.dearby.application.organization.importing.ImportSnapshot
import io.wid.dearby.application.organization.required.OrganizationImportStore
import io.wid.dearby.domain.organization.OrganizationDesignation
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationIdentifier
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
}
