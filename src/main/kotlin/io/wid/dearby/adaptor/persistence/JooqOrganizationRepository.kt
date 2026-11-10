package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.OrganizationsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.application.organization.required.OrganizationRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationId
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL.field
import org.jooq.impl.DSL.name
import org.jooq.impl.DSL.noCondition
import org.jooq.impl.DSL.select
import org.jooq.impl.DSL.table
import org.jooq.impl.SQLDataType
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 조직(organizations). 외래 키(parent_id, 프로그램의 organization_id) 위반은 제약 이름으로 가려 도메인 오류로 바꾼다
@Repository
class JooqOrganizationRepository(private val dslContext: DSLContext) : OrganizationRepository {

    override fun findById(id: OrganizationId): Organization? =
        dslContext.selectFrom(ORGANIZATIONS).where(ORGANIZATIONS.ID.eq(id)).fetchOne()?.toOrganization()

    override fun findForUpdate(id: OrganizationId): Organization? =
        dslContext.selectFrom(ORGANIZATIONS).where(ORGANIZATIONS.ID.eq(id)).forUpdate().fetchOne()?.toOrganization()

    override fun findPage(offset: Long, limit: Int): List<Organization> = findPageWhere(noCondition(), offset, limit)

    override fun count(): Int = dslContext.fetchCount(ORGANIZATIONS)

    override fun findChildren(parentId: OrganizationId, offset: Long, limit: Int): List<Organization> =
        findPageWhere(ORGANIZATIONS.PARENT_ID.eq(parentId), offset, limit)

    override fun countChildren(parentId: OrganizationId): Int =
        dslContext.fetchCount(ORGANIZATIONS, ORGANIZATIONS.PARENT_ID.eq(parentId))

    // 재귀 CTE 한 번: ids에서 parent_id를 따라 위로 올라가며 id를 모은 뒤 그 행들을 읽는다.
    // union은 같은 id를 버리므로 저장된 계층이 어긋나 순환이 있어도 끝난다
    override fun findWithAncestors(ids: Collection<OrganizationId>): List<Organization> {
        val upward = name("upward")
        val upwardId = field(name("upward", "id"), SQLDataType.UUID)
        val ancestry = upward.fields("id").`as`(
            select(ORGANIZATIONS.ID)
                .from(ORGANIZATIONS)
                .where(ORGANIZATIONS.ID.`in`(ids))
                .union(
                    select(ORGANIZATIONS.PARENT_ID)
                        .from(ORGANIZATIONS)
                        .join(table(upward)).on(ORGANIZATIONS.ID.eq(upwardId))
                        .where(ORGANIZATIONS.PARENT_ID.isNotNull),
                ),
        )
        return dslContext.withRecursive(ancestry)
            .selectFrom(ORGANIZATIONS)
            .where(ORGANIZATIONS.ID.`in`(select(upwardId).from(ancestry)))
            .fetch { it.toOrganization() }
    }

    override fun create(organization: Organization, createdAt: OffsetDateTime) {
        translated(organization) {
            dslContext.insertInto(ORGANIZATIONS)
                .set(ORGANIZATIONS.ID, organization.id)
                .set(values(organization))
                .set(ORGANIZATIONS.CREATED_AT, createdAt)
                .execute()
        }
    }

    override fun update(organization: Organization) {
        translated(organization) {
            dslContext.update(ORGANIZATIONS)
                .set(values(organization))
                .where(ORGANIZATIONS.ID.eq(organization.id))
                .execute()
        }
    }

    override fun delete(id: OrganizationId): Boolean = try {
        dslContext.deleteFrom(ORGANIZATIONS).where(ORGANIZATIONS.ID.eq(id)).execute() == 1
    } catch (e: DataIntegrityViolationException) {
        throw when (constraintOf(e)) {
            PARENT_KEY -> ConflictException(
                "하위 조직이 있는 조직은 지울 수 없습니다. 하위 조직을 먼저 옮기거나 지워 주세요",
                "Organization has children: $id",
                "HAS_CHILDREN",
            )

            PROGRAM_KEY -> ConflictException(
                "프로그램이 있는 조직은 지울 수 없습니다. 프로그램을 먼저 옮기거나 지워 주세요",
                "Organization has programs: $id",
                "HAS_PROGRAMS",
            )

            else -> e
        }
    }

    // 트랜잭션 단위 advisory lock: 트랜잭션이 끝나면 풀린다. 키는 이 용도로만 쓴다
    override fun lockHierarchy() {
        dslContext.fetch("select pg_advisory_xact_lock(hashtext(?))", HIERARCHY_LOCK)
    }

    // 이름이 같으면 id 순이라 쪽을 넘겨도 순서가 흔들리지 않는다. 이름 정렬은 열의 ICU 한국어 정렬을 따른다
    private fun findPageWhere(condition: Condition, offset: Long, limit: Int): List<Organization> =
        dslContext.selectFrom(ORGANIZATIONS)
            .where(condition)
            .orderBy(ORGANIZATIONS.NAME, ORGANIZATIONS.ID)
            .limit(limit)
            .offset(offset)
            .fetch { it.toOrganization() }

    // 만들기·고치기가 함께 쓰는 값(id·만든 시각 밖의 모든 칸)
    private fun values(organization: Organization): Map<Field<*>, Any?> = mapOf(
        ORGANIZATIONS.NAME to organization.name,
        ORGANIZATIONS.PARENT_ID to organization.parentId,
        ORGANIZATIONS.LOGO_URL to organization.logoUrl,
        ORGANIZATIONS.BRAND_COLOR to organization.brandColor,
        ORGANIZATIONS.INITIAL to organization.initial,
    )

    private fun <T> translated(organization: Organization, write: () -> T): T = try {
        write()
    } catch (e: DataIntegrityViolationException) {
        throw when (constraintOf(e)) {
            PARENT_KEY -> InvalidInputException(
                "상위 조직을 찾을 수 없습니다",
                "Parent organization not found: ${organization.parentId}",
            )

            else -> e
        }
    }

    private fun constraintOf(e: DataIntegrityViolationException): String? = generateSequence<Throwable>(e) { it.cause }
        .filterIsInstance<PSQLException>().firstOrNull()?.serverErrorMessage?.constraint

    private fun OrganizationsRecord.toOrganization() = Organization(
        id = id!!,
        name = name!!,
        parentId = parentId,
        logoUrl = logoUrl,
        brandColor = brandColor,
        initial = initial!!,
    )

    private companion object {
        const val PARENT_KEY = "organizations_parent_id_fkey" // PostgreSQL 기본 이름
        const val PROGRAM_KEY = "programs_organization_id_fkey" // 프로그램이 조직을 가리키는 외래 키(V22)
        const val HIERARCHY_LOCK = "organizations.parent_id"
    }
}
