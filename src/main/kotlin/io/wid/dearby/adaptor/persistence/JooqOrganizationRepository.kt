package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.OrganizationsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATION_DESIGNATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATION_IDENTIFIERS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATION_LOGO_FETCHES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.organization.OrganizationListFilter
import io.wid.dearby.application.organization.QueryRegions
import io.wid.dearby.application.organization.required.OrganizationRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.organization.Address
import io.wid.dearby.domain.organization.AutoLogo
import io.wid.dearby.domain.organization.Coordinates
import io.wid.dearby.domain.organization.Establishment
import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationAttributes
import io.wid.dearby.domain.organization.OrganizationDesignation
import io.wid.dearby.domain.organization.OrganizationDesignationKind
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationIdentifier
import io.wid.dearby.domain.organization.OrganizationIdentifierSource
import io.wid.dearby.domain.organization.OrganizationKind
import io.wid.dearby.domain.organization.Region
import io.wid.dearby.domain.organization.Regions
import io.wid.dearby.domain.organization.SchoolCategory
import io.wid.dearby.domain.organization.SchoolDetails
import io.wid.dearby.domain.organization.SchoolKind
import io.wid.dearby.domain.organization.SchoolUnit
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL.and
import org.jooq.impl.DSL.concat
import org.jooq.impl.DSL.count
import org.jooq.impl.DSL.field
import org.jooq.impl.DSL.inline
import org.jooq.impl.DSL.lower
import org.jooq.impl.DSL.name
import org.jooq.impl.DSL.noCondition
import org.jooq.impl.DSL.or
import org.jooq.impl.DSL.select
import org.jooq.impl.DSL.table
import org.jooq.impl.DSL.`when`
import org.jooq.impl.SQLDataType
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 조직(organizations). 외래 키(parent_id, 프로그램의 organization_id, 현직업이 가리키는 조직별 직업)와 미확인 이름 유일 색인 위반은
// 제약 이름으로 가려 도메인 오류로 바꾼다. 만든 사람의 탈퇴는 users.deleted_at을 읽기만 해서 안다
@Repository
@Suppress("TooManyFunctions") // 포트(OrganizationRepository)의 쿼리마다 함수 하나다
class JooqOrganizationRepository(private val dslContext: DSLContext) : OrganizationRepository {

    override fun findById(id: OrganizationId): Organization? =
        dslContext.selectFrom(ORGANIZATIONS).where(ORGANIZATIONS.ID.eq(id)).fetchOne()?.toOrganization()

    override fun findForUpdate(id: OrganizationId): Organization? =
        dslContext.selectFrom(ORGANIZATIONS).where(ORGANIZATIONS.ID.eq(id)).forUpdate().fetchOne()?.toOrganization()

    // 이름 검색(#176)은 ILIKE '%글자%'(jOOQ가 %·_를 이스케이프한다)이고 이름이 그 글자로 시작하는 조직을 앞에 둔다. 그다음 학교 안의
    // 단위(단과대학 · 대학원 · 학과)를 학교 · 회사 등 뒤에 둔다(학과가 수만 개라 목록 · 검색을 덮지 않게).
    // 이름이 같으면 바로 위 상위 조직의 이름 순(최상위 먼저), 그다음 id 순이다(#212: 대변인 69곳이 상위 가나다순으로 선다).
    // 바로 위 상위 하나만 잇는다(PARENT, 사슬 전체를 재귀로 이으면 약 200ms로 크게 느렸다). 색인 없이 확인 여부로 거른 행을 훑는다:
    // 가져오기 뒤 수만 행이면 충분하고, 느려지면 pg_trgm 색인을 더한다. 검색어의 지역 낱말로만 맞은 조직(#228)은 이름이 맞은 조직 뒤다
    override fun findPage(filter: OrganizationListFilter, offset: Long, limit: Int): List<Organization> {
        val searchFirst = filter.query?.let { searchRank(it, filter.queryRegions) }
        val subUnitLast = `when`(ORGANIZATIONS.SCHOOL_UNIT.`in`(SUB_UNITS), inline(1)).otherwise(inline(0))
        return dslContext.select(ORGANIZATIONS.asterisk())
            .from(ORGANIZATIONS)
            .leftJoin(PARENT).on(PARENT.ID.eq(ORGANIZATIONS.PARENT_ID))
            .where(pageCondition(filter))
            .orderBy(
                listOfNotNull(
                    searchFirst?.asc(),
                    subUnitLast.asc(),
                    ORGANIZATIONS.NAME.asc(),
                    PARENT.NAME.asc().nullsFirst(),
                    ORGANIZATIONS.ID.asc(),
                ),
            )
            .limit(limit)
            .offset(offset)
            .fetchInto(ORGANIZATIONS)
            .map { it.toOrganization() }
    }

    // 검색어가 상위 이름까지 볼 수 있어 같은 조인으로 센다(상위 칸을 쓰지 않으면 PostgreSQL이 조인을 뺀다)
    override fun count(filter: OrganizationListFilter): Int = dslContext.fetchCount(
        dslContext.selectOne()
            .from(ORGANIZATIONS)
            .leftJoin(PARENT).on(PARENT.ID.eq(ORGANIZATIONS.PARENT_ID))
            .where(pageCondition(filter)),
    )

    override fun findRegionsOfCities(cityNames: Collection<String>): Set<Region> {
        if (cityNames.isEmpty()) return emptySet()
        return dslContext.selectDistinct(ORGANIZATIONS.REGION_PROVINCE, ORGANIZATIONS.REGION_CITY)
            .from(ORGANIZATIONS)
            .where(ORGANIZATIONS.REGION_CITY.`in`(cityNames))
            .fetchSet { (province, city) -> Region(province!!, city!!) } // 시군구가 있으면 시도도 있다(DB check)
    }

    // 미확인 조직도 운영자가 상위 조직을 둘 수 있어(상위는 확인된 조직만) 하위 조직 목록에서 뺀다
    // 상위가 같아 이름이 같으면 id 순이다(쪽을 넘겨도 순서가 흔들리지 않는다). 이름 정렬은 열의 ICU 한국어 정렬을 따른다
    override fun findChildren(parentId: OrganizationId, offset: Long, limit: Int): List<Organization> =
        dslContext.selectFrom(ORGANIZATIONS)
            .where(childOf(parentId))
            .orderBy(ORGANIZATIONS.NAME.asc(), ORGANIZATIONS.ID.asc())
            .limit(limit)
            .offset(offset)
            .fetch { it.toOrganization() }

    override fun countChildren(parentId: OrganizationId): Int = dslContext.fetchCount(ORGANIZATIONS, childOf(parentId))

    // parent_id 색인으로 쪽의 조직(최대 100곳) 아래만 센다. 하위 조직 목록과 같이 미확인 하위 조직은 세지 않는다
    override fun countChildrenOf(ids: Collection<OrganizationId>): Map<OrganizationId, Int> {
        if (ids.isEmpty()) return emptyMap()
        return dslContext.select(ORGANIZATIONS.PARENT_ID, count())
            .from(ORGANIZATIONS)
            .where(ORGANIZATIONS.PARENT_ID.`in`(ids), ORGANIZATIONS.VERIFIED.isTrue)
            .groupBy(ORGANIZATIONS.PARENT_ID)
            .fetchMap({ it.value1()!! }, { it.value2() })
    }

    override fun findIdsWithIdentifier(
        ids: Collection<OrganizationId>,
        source: OrganizationIdentifierSource,
    ): Set<OrganizationId> {
        if (ids.isEmpty()) return emptySet()
        return dslContext.select(ORGANIZATION_IDENTIFIERS.ORGANIZATION_ID)
            .from(ORGANIZATION_IDENTIFIERS)
            .where(ORGANIZATION_IDENTIFIERS.ORGANIZATION_ID.`in`(ids), ORGANIZATION_IDENTIFIERS.SOURCE.eq(source.name))
            .fetchSet { it.value1()!! }
    }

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

    override fun create(organization: Organization, createdAt: OffsetDateTime, createdBy: UserId?) {
        translated(organization) {
            dslContext.insertInto(ORGANIZATIONS)
                .set(ORGANIZATIONS.ID, organization.id)
                .set(values(organization))
                .set(ORGANIZATIONS.CREATED_AT, createdAt)
                .set(ORGANIZATIONS.CREATED_BY, createdBy)
                .execute()
        }
    }

    // 미확인 이름 유일 색인(organizations_unverified_name_key)에 걸리면 넣지 않고(on conflict do nothing) 그 행을 읽는다.
    // 넣고 읽는 사이에 운영자가 그 조직을 확인하면 읽을 것이 없어 한 번 더 넣는다
    override fun findOrCreateUnverified(
        candidate: Organization,
        createdAt: OffsetDateTime,
        createdBy: UserId,
    ): OrganizationId {
        check(!candidate.verified) { "Verified candidate: ${candidate.id}" }
        repeat(2) {
            dslContext.insertInto(ORGANIZATIONS)
                .set(ORGANIZATIONS.ID, candidate.id)
                .set(values(candidate))
                .set(ORGANIZATIONS.CREATED_AT, createdAt)
                .set(ORGANIZATIONS.CREATED_BY, createdBy)
                .onConflictDoNothing()
                .execute()
            dslContext.select(ORGANIZATIONS.ID)
                .from(ORGANIZATIONS)
                .where(ORGANIZATIONS.VERIFIED.isFalse, lower(ORGANIZATIONS.NAME).eq(lower(candidate.name)))
                .fetchOne()
                ?.let { return it.value1()!! }
        }
        error("Unverified organization not found after insert: ${candidate.name}")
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

            // 조직을 지우면 조직별 직업이 cascade로 지워지려다 그것을 가리키는 현직업에 막힌다
            CURRENT_JOB_KEY -> ConflictException(
                "현직업으로 고른 사람이 있는 조직은 지울 수 없습니다. 미확인 조직은 다른 조직으로 합쳐 주세요",
                "Organization has current jobs: $id",
                "HAS_CURRENT_JOBS",
            )

            else -> e
        }
    }

    override fun forgetCreatorsWithdrawnBefore(before: OffsetDateTime): Int = dslContext.update(ORGANIZATIONS)
        .setNull(ORGANIZATIONS.CREATED_BY)
        .where(ORGANIZATIONS.CREATED_BY.`in`(select(USERS.ID).from(USERS).where(USERS.DELETED_AT.lt(before))))
        .execute()

    override fun findIdentifiers(id: OrganizationId): List<OrganizationIdentifier> =
        dslContext.select(ORGANIZATION_IDENTIFIERS.SOURCE, ORGANIZATION_IDENTIFIERS.VALUE)
            .from(ORGANIZATION_IDENTIFIERS)
            .where(ORGANIZATION_IDENTIFIERS.ORGANIZATION_ID.eq(id))
            .orderBy(ORGANIZATION_IDENTIFIERS.SOURCE)
            .fetch { (source, value) ->
                OrganizationIdentifier(OrganizationIdentifierSource.valueOf(source!!), value!!)
            }

    override fun findDesignations(id: OrganizationId): List<OrganizationDesignation> = dslContext.select(
        ORGANIZATION_DESIGNATIONS.KIND,
        ORGANIZATION_DESIGNATIONS.YEAR,
        ORGANIZATION_DESIGNATIONS.SOURCE_URL,
    )
        .from(ORGANIZATION_DESIGNATIONS)
        .where(ORGANIZATION_DESIGNATIONS.ORGANIZATION_ID.eq(id))
        .orderBy(ORGANIZATION_DESIGNATIONS.YEAR.desc(), ORGANIZATION_DESIGNATIONS.KIND)
        .fetch { (kind, year, sourceUrl) ->
            OrganizationDesignation(OrganizationDesignationKind.valueOf(kind!!), year!!.toInt(), sourceUrl)
        }

    // 지우고 다시 넣는다. 다른 조직이 같은 값을 가지면 유일 키(organization_identifiers_value_key)가 막는다
    override fun replaceIdentifiers(id: OrganizationId, identifiers: List<OrganizationIdentifier>) {
        dslContext.deleteFrom(ORGANIZATION_IDENTIFIERS).where(ORGANIZATION_IDENTIFIERS.ORGANIZATION_ID.eq(id)).execute()
        try {
            identifiers.forEach {
                dslContext.insertInto(ORGANIZATION_IDENTIFIERS)
                    .set(ORGANIZATION_IDENTIFIERS.ORGANIZATION_ID, id)
                    .set(ORGANIZATION_IDENTIFIERS.SOURCE, it.source.name)
                    .set(ORGANIZATION_IDENTIFIERS.VALUE, it.value)
                    .execute()
            }
        } catch (e: DataIntegrityViolationException) {
            if (constraintOf(e) != IDENTIFIER_VALUE_KEY) throw e
            throw ConflictException(
                "같은 식별 번호를 가진 다른 조직이 있습니다",
                "Organization identifier taken: $identifiers for $id",
                "IDENTIFIER_TAKEN",
            )
        }
    }

    override fun replaceDesignations(id: OrganizationId, designations: List<OrganizationDesignation>) {
        dslContext.deleteFrom(
            ORGANIZATION_DESIGNATIONS,
        ).where(ORGANIZATION_DESIGNATIONS.ORGANIZATION_ID.eq(id)).execute()
        designations.forEach {
            dslContext.insertInto(ORGANIZATION_DESIGNATIONS)
                .set(ORGANIZATION_DESIGNATIONS.ORGANIZATION_ID, id)
                .set(ORGANIZATION_DESIGNATIONS.KIND, it.kind.name)
                .set(ORGANIZATION_DESIGNATIONS.YEAR, it.year.toShort())
                .set(ORGANIZATION_DESIGNATIONS.SOURCE_URL, it.sourceUrl)
                .execute()
        }
    }

    override fun forgetLogoFetch(id: OrganizationId) {
        dslContext.deleteFrom(
            ORGANIZATION_LOGO_FETCHES,
        ).where(ORGANIZATION_LOGO_FETCHES.ORGANIZATION_ID.eq(id)).execute()
    }

    // 트랜잭션 단위 advisory lock: 트랜잭션이 끝나면 풀린다. 키는 이 용도로만 쓴다
    override fun lockHierarchy() {
        dslContext.fetch("select pg_advisory_xact_lock(hashtext(?))", HIERARCHY_LOCK)
    }

    // 만들기·고치기가 함께 쓰는 값(id·만든 시각 밖의 모든 칸)
    private fun values(organization: Organization): Map<Field<*>, Any?> = searchRegionValues(organization) + mapOf(
        ORGANIZATIONS.NAME to organization.name,
        ORGANIZATIONS.PARENT_ID to organization.parentId,
        ORGANIZATIONS.LOGO_URL to organization.logoUrl,
        ORGANIZATIONS.BRAND_COLOR to organization.brandColor,
        ORGANIZATIONS.INITIAL to organization.initial,
        ORGANIZATIONS.VERIFIED to organization.verified,
        ORGANIZATIONS.KIND to organization.attributes.kind?.name,
        ORGANIZATIONS.SCHOOL_KIND to organization.attributes.school?.kind?.name,
        ORGANIZATIONS.ESTABLISHMENT to organization.attributes.school?.establishment?.name,
        ORGANIZATIONS.HAS_MEDICAL_SCHOOL to organization.attributes.school?.hasMedicalSchool,
        ORGANIZATIONS.SCHOOL_UNIT to organization.attributes.school?.unit?.name,
        ORGANIZATIONS.AUTO_ICON_URL to organization.autoLogo.iconUrl,
        ORGANIZATIONS.AUTO_ICON_SOURCE_URL to organization.autoLogo.iconSourceUrl,
        ORGANIZATIONS.AUTO_WIDE_LOGO_URL to organization.autoLogo.wideUrl,
        ORGANIZATIONS.AUTO_WIDE_LOGO_SOURCE_URL to organization.autoLogo.wideSourceUrl,
        ORGANIZATIONS.AUTO_LOGO_FETCHED_AT to organization.autoLogo.fetchedAt,
        ORGANIZATIONS.AUTO_LOGO_BLOCKED to organization.autoLogo.blocked,
        ORGANIZATIONS.HOMEPAGE_DOMAIN to organization.attributes.homepageDomain,
        ORGANIZATIONS.ROAD_ADDRESS to organization.attributes.address?.road,
        ORGANIZATIONS.LOT_ADDRESS to organization.attributes.address?.lot,
        ORGANIZATIONS.LATITUDE to organization.attributes.coordinates?.latitude,
        ORGANIZATIONS.LONGITUDE to organization.attributes.coordinates?.longitude,
    )

    // 검색 지역(#228)은 쓸 때마다 이름 · 종류 · 주소에서 다시 계산한다
    private fun searchRegionValues(organization: Organization): Map<Field<*>, Any?> {
        val region = Regions.forSearch(
            organization.name,
            organization.attributes.kind == OrganizationKind.GOVERNMENT,
            organization.attributes.address?.road,
            organization.attributes.address?.lot,
        )
        return mapOf(ORGANIZATIONS.REGION_PROVINCE to region?.province, ORGANIZATIONS.REGION_CITY to region?.city)
    }

    private fun <T> translated(organization: Organization, write: () -> T): T = try {
        write()
    } catch (e: DataIntegrityViolationException) {
        throw when (constraintOf(e)) {
            PARENT_KEY -> InvalidInputException(
                "상위 조직을 찾을 수 없습니다",
                "Parent organization not found: ${organization.parentId}",
            )

            UNVERIFIED_NAME_KEY -> ConflictException(
                "같은 이름의 미확인 조직이 있습니다. 그 조직으로 합쳐 주세요",
                "Unverified organization name taken: ${organization.name}",
                "ORGANIZATION_NAME_TAKEN",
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
        verified = verified!!,
        attributes = OrganizationAttributes(
            kind = kind?.let(OrganizationKind::valueOf),
            // 학교 세부는 셋 가운데 하나라도 있으면 둔다(DB check가 학교에만 두게 한다)
            school = SchoolDetails.of(
                schoolKind?.let(SchoolKind::valueOf),
                establishment?.let(Establishment::valueOf),
                hasMedicalSchool,
                schoolUnit?.let(SchoolUnit::valueOf),
            ),
            homepageDomain = homepageDomain,
            address = if (roadAddress == null && lotAddress == null) null else Address(roadAddress, lotAddress),
            coordinates = latitude?.let { Coordinates(it, longitude!!) },
        ),
        autoLogo = AutoLogo(
            autoIconUrl,
            autoIconSourceUrl,
            autoWideLogoUrl,
            autoWideLogoSourceUrl,
            autoLogoFetchedAt,
            autoLogoBlocked!!,
        ),
    )

    // 목록 조건(#210)은 모두 and로 잇는다. 학교 갈래는 여럿이면 or다
    private fun pageCondition(filter: OrganizationListFilter): Condition = and(
        ORGANIZATIONS.VERIFIED.eq(filter.verified),
        filter.query?.let { searchCondition(it, filter.queryRegions) } ?: noCondition(),
        if (filter.kinds.isEmpty()) noCondition() else ORGANIZATIONS.KIND.`in`(filter.kinds.map { it.name }),
        if (filter.schoolCategories.isEmpty()) noCondition() else or(filter.schoolCategories.map(::schoolCategoryOf)),
        if (filter.topLevel) ORGANIZATIONS.PARENT_ID.isNull else noCondition(),
        filter.region?.let { inRegions(setOf(it)) } ?: noCondition(),
    )

    // 검색어(#228): 이름이 검색어에 맞거나, 지역 낱말마다 그 지역 가운데 하나에 있고 나머지 낱말이 이름에 맞는 조직(나머지가 없으면 지역만)
    private fun searchCondition(query: String, regions: QueryRegions?): Condition {
        val byName = matches(query, prefix = false)
        if (regions == null) return byName
        val inTerms = and(regions.terms.map(::inRegions))
        return byName.or(regions.rest?.let { inTerms.and(matches(it, prefix = false)) } ?: inTerms)
    }

    // 검색의 앞뒤: 이름이 검색어로 시작 0, 이름에 검색어가 듦 1(#176), 지역 낱말로만 맞은 조직 2(#228)
    private fun searchRank(query: String, regions: QueryRegions?): Field<Int> {
        val prefixFirst = `when`(matches(query, prefix = true), inline(0))
        if (regions == null) return prefixFirst.otherwise(inline(1))
        return prefixFirst.`when`(matches(query, prefix = false), inline(1)).otherwise(inline(2))
    }

    // regions 가운데 하나에 있는 조직(시군구가 없으면 시도 전체). 지역 칸은 행의 뒤쪽이라 바로 견주면 훑는 모든 행을 끝까지 읽어
    // 검색 쿼리마다 약 8ms 늘었다(2026-11-12 로컬). 색인(organizations_region_city_idx)으로 id를 먼저 모으고 그 안에 드는지만 본다
    private fun inRegions(regions: Set<Region>): Condition = ORGANIZATIONS.ID.`in`(
        select(REGIONAL.ID).from(REGIONAL).where(
            or(
                regions.map { region ->
                    REGIONAL.REGION_PROVINCE.eq(region.province)
                        .and(region.city?.let(REGIONAL.REGION_CITY::eq) ?: noCondition())
                },
            ),
        ),
    )

    // 이름이 검색어와 맞는지(contains · startsWith). 띄어 쓴 검색어는 "바로 위 상위 이름 + 공백 + 이름"에도 맞춘다(#212: "행정안전부 대변인",
    // 이름을 줄인 대학원의 "부산대학교 간호"). 상위 이름만 친 검색어로 하위가 모두 딸려 오지 않게 띄어 쓴 검색어에만 넓힌다
    private fun matches(query: String, prefix: Boolean): Condition {
        val name = ORGANIZATIONS.NAME
        val byName = if (prefix) name.startsWithIgnoreCase(query) else name.containsIgnoreCase(query)
        if (' ' !in query) return byName
        val fullName = concat(PARENT.NAME, inline(" "), ORGANIZATIONS.NAME)
        return byName.or(if (prefix) fullName.startsWithIgnoreCase(query) else fullName.containsIgnoreCase(query))
    }

    // 학교 갈래: 세부 종류 묶음(SchoolCategory.kinds)에 더해 학교 안의 단위는 대학교 갈래로, 세부 종류를 모르는 학교 본체는 기타로 센다.
    // 세부 종류 · 단위가 있으면 종류는 학교다(DB check)
    private fun schoolCategoryOf(category: SchoolCategory): Condition {
        val kinds = ORGANIZATIONS.SCHOOL_KIND.`in`(category.kinds.map { it.name })
        return when (category) {
            SchoolCategory.HIGHER_EDUCATION -> kinds.or(ORGANIZATIONS.SCHOOL_UNIT.`in`(SUB_UNITS))

            SchoolCategory.OTHER -> kinds.or(
                ORGANIZATIONS.KIND.eq(OrganizationKind.SCHOOL.name)
                    .and(ORGANIZATIONS.SCHOOL_KIND.isNull)
                    .and(
                        ORGANIZATIONS.SCHOOL_UNIT.isNull.or(ORGANIZATIONS.SCHOOL_UNIT.eq(SchoolUnit.INSTITUTION.name)),
                    ),
            )

            else -> kinds
        }
    }

    private fun childOf(parentId: OrganizationId): Condition =
        ORGANIZATIONS.PARENT_ID.eq(parentId).and(ORGANIZATIONS.VERIFIED.isTrue)

    private companion object {
        const val PARENT_KEY = "organizations_parent_id_fkey" // PostgreSQL 기본 이름
        const val PROGRAM_KEY = "programs_organization_id_fkey" // 프로그램이 조직을 가리키는 외래 키(V22)
        const val UNVERIFIED_NAME_KEY = "organizations_unverified_name_key" // 미확인 조직의 같은 이름(V28)
        const val CURRENT_JOB_KEY = "profile_current_jobs_organization_job_id_fkey" // 현직업이 조직별 직업을 가리키는 외래 키(V28)
        val SUB_UNITS = (SchoolUnit.entries - SchoolUnit.INSTITUTION).map { it.name } // 학교 안의 단위(SchoolCategory.of와 같다)
        const val IDENTIFIER_VALUE_KEY = "organization_identifiers_value_key" // 한 출처의 값은 한 조직만(V37)
        const val HIERARCHY_LOCK = "organizations.parent_id"
        val PARENT = ORGANIZATIONS.`as`("parent") // 목록 · 검색이 잇는 바로 위 상위 조직(#212)
        val REGIONAL = ORGANIZATIONS.`as`("regional") // 지역 조건이 id를 모으는 부분 질의(#228)
    }
}
