package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.OrganizationsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.application.organization.required.OrganizationRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationId
import org.jooq.DSLContext
import org.jooq.Field
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 조직(organizations). 유일 키(slug)·외래 키(parent_id) 위반은 제약 이름으로 가려 도메인 오류로 바꾼다(PostgreSQL 기본 이름)
@Repository
class JooqOrganizationRepository(private val dslContext: DSLContext) : OrganizationRepository {

    override fun findById(id: OrganizationId): Organization? =
        dslContext.selectFrom(ORGANIZATIONS).where(ORGANIZATIONS.ID.eq(id)).fetchOne()?.toOrganization()

    override fun findBySlug(slug: String): Organization? =
        dslContext.selectFrom(ORGANIZATIONS).where(ORGANIZATIONS.SLUG.eq(slug)).fetchOne()?.toOrganization()

    // 이름이 같으면 id 순이라 쪽을 넘겨도 순서가 흔들리지 않는다. 이름 정렬은 열의 ICU 한국어 정렬을 따른다
    override fun findChildren(parentId: OrganizationId): List<Organization> = dslContext.selectFrom(ORGANIZATIONS)
        .where(ORGANIZATIONS.PARENT_ID.eq(parentId))
        .orderBy(ORGANIZATIONS.NAME, ORGANIZATIONS.ID)
        .fetch { it.toOrganization() }

    override fun findPage(offset: Long, limit: Int): List<Organization> = dslContext.selectFrom(ORGANIZATIONS)
        .orderBy(ORGANIZATIONS.NAME, ORGANIZATIONS.ID)
        .limit(limit)
        .offset(offset)
        .fetch { it.toOrganization() }

    override fun count(): Int = dslContext.fetchCount(ORGANIZATIONS)

    override fun create(organization: Organization) {
        translated(organization) {
            dslContext.insertInto(ORGANIZATIONS)
                .set(ORGANIZATIONS.ID, organization.id)
                .set(values(organization))
                .set(ORGANIZATIONS.CREATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .execute()
        }
    }

    override fun update(organization: Organization): Boolean = translated(organization) {
        dslContext.update(ORGANIZATIONS)
            .set(values(organization))
            .where(ORGANIZATIONS.ID.eq(organization.id))
            .execute() == 1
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

            else -> e
        }
    }

    // 트랜잭션 단위 advisory lock: 트랜잭션이 끝나면 풀린다. 키는 이 용도로만 쓴다
    override fun lockHierarchy() {
        dslContext.fetch("select pg_advisory_xact_lock(hashtext(?))", HIERARCHY_LOCK)
    }

    // 만들기·고치기가 함께 쓰는 값(id·만든 시각 밖의 모든 칸)
    private fun values(organization: Organization): Map<Field<*>, Any?> = mapOf(
        ORGANIZATIONS.SLUG to organization.slug,
        ORGANIZATIONS.NAME to organization.name,
        ORGANIZATIONS.DESCRIPTION to organization.description,
        ORGANIZATIONS.PARENT_ID to organization.parentId,
        ORGANIZATIONS.LOGO_URL to organization.logoUrl,
        ORGANIZATIONS.BRAND_COLOR to organization.brandColor,
        ORGANIZATIONS.INITIAL to organization.initial,
    )

    // 유일 키 위반은 DuplicateKeyException(DataIntegrityViolationException의 하위 타입)이라 먼저 잡는다
    private fun <T> translated(organization: Organization, write: () -> T): T = try {
        write()
    } catch (e: DuplicateKeyException) {
        throw when (constraintOf(e)) {
            SLUG_KEY -> ConflictException(
                "이미 다른 조직이 쓰는 주소입니다",
                "Organization slug already taken: ${organization.slug}",
                "SLUG_ALREADY_TAKEN",
            )

            else -> e
        }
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
        slug = slug!!,
        name = name!!,
        description = description,
        parentId = parentId,
        logoUrl = logoUrl,
        brandColor = brandColor,
        initial = initial!!,
    )

    private companion object {
        const val SLUG_KEY = "organizations_slug_key"
        const val PARENT_KEY = "organizations_parent_id_fkey"
        const val HIERARCHY_LOCK = "organizations.parent_id"
    }
}
