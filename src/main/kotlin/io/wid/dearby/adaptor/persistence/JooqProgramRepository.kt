package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ProgramsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAM_TAGS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.TAGS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.activity.ActivityLocationFilter
import io.wid.dearby.application.program.ActivityCounts
import io.wid.dearby.application.program.DiscoverFieldCounts
import io.wid.dearby.application.program.ProgramActivityStats
import io.wid.dearby.application.program.ProgramListFilter
import io.wid.dearby.application.program.ProgramOpener
import io.wid.dearby.application.program.ProgramScope
import io.wid.dearby.application.program.RecruitingOrganization
import io.wid.dearby.application.program.required.ProgramRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.program.Program
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.program.ProgramImage
import io.wid.dearby.domain.program.ProgramIntro
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.program.ProgramVisibility
import io.wid.dearby.domain.region.Region
import io.wid.dearby.domain.tag.TagId
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.impl.DSL.count
import org.jooq.impl.DSL.countDistinct
import org.jooq.impl.DSL.exists
import org.jooq.impl.DSL.field
import org.jooq.impl.DSL.max
import org.jooq.impl.DSL.noCondition
import org.jooq.impl.DSL.select
import org.jooq.impl.DSL.selectOne
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 프로그램과 붙인 태그(programs·program_tags). 외래 키(조직·태그, 활동의 program_id)와 같은 조직 안 같은 이름(유일 색인) 위반은
// 제약 이름으로 가려 도메인 오류로 바꾼다.
// 고치기는 통째 저장이라 붙인 태그는 지우고 다시 넣는다. 여러 테이블에 쓰는 일은 ProgramService의 트랜잭션 안에서 돈다.
// 조회는 프로그램 행과 붙인 태그를 두 번에 읽으므로 부르는 쪽이 한 시점의 DB를 보게 한다(ProgramService)
@Repository
@Suppress("TooManyFunctions") // 포트(ProgramRepository)의 쿼리마다 함수 하나다
class JooqProgramRepository(private val dslContext: DSLContext) : ProgramRepository {

    override fun findById(id: ProgramId): Program? =
        programs(dslContext.selectFrom(PROGRAMS).where(PROGRAMS.ID.eq(id)).fetch()).singleOrNull()

    override fun findForUpdate(id: ProgramId): Program? =
        programs(dslContext.selectFrom(PROGRAMS).where(PROGRAMS.ID.eq(id)).forUpdate().fetch()).singleOrNull()

    override fun findByIds(ids: Collection<ProgramId>): List<Program> = if (ids.isEmpty()) {
        emptyList()
    } else {
        programs(
            dslContext.selectFrom(PROGRAMS).where(PROGRAMS.ID.`in`(ids)).orderBy(PROGRAMS.NAME, PROGRAMS.ID).fetch(),
        )
    }

    // 이름이 같으면 id 순이라 쪽을 넘겨도 순서가 흔들리지 않는다. 이름 정렬은 열의 ICU 한국어 정렬을 따른다.
    // 조직 · 지역 · 분야별 목록은 그 앞에 최근 활동 순(프로그램마다 활동 기준일의 최댓값, 내림차순, 없으면 끝)을 둔다.
    // 지역도 그 프로그램의 모든 활동으로 센다(행에 보이는 "최근 활동"과 순서가 맞게)
    override fun findPage(
        scope: ProgramScope,
        filter: ProgramListFilter,
        now: LocalDateTime,
        offset: Long,
        limit: Int,
    ): List<Program> = programs(
        dslContext.selectFrom(PROGRAMS)
            .where(of(scope, now)).and(ProgramListing.filtered(filter))
            .orderBy(
                listOfNotNull(
                    latestActivityDate().desc().nullsLast().takeUnless { scope == ProgramScope.All },
                    PROGRAMS.NAME.asc(),
                    PROGRAMS.ID.asc(),
                ),
            )
            .limit(limit)
            .offset(offset)
            .fetch(),
    )

    override fun count(scope: ProgramScope, filter: ProgramListFilter, now: LocalDateTime): Int =
        dslContext.fetchCount(PROGRAMS, of(scope, now).and(ProgramListing.filtered(filter)))

    // 연 사람의 프로필(이름 · 핸들 · 사진 키, 이름이 비면 핸들). 탈퇴했거나 프로필이 없으면 빠진다(ProgramListing의 hostActive와 같다)
    override fun findOpeners(userIds: Collection<UserId>): Map<UserId, ProgramOpener> = if (userIds.isEmpty()) {
        emptyMap()
    } else {
        dslContext.select(PROFILES.USER_ID, PROFILES.NAME, PROFILES.HANDLE, PROFILES.IMAGE_KEY)
            .from(PROFILES).join(USERS).on(USERS.ID.eq(PROFILES.USER_ID))
            .where(PROFILES.USER_ID.`in`(userIds))
            .and(PROFILES.DELETED_AT.isNull)
            .and(USERS.DELETED_AT.isNull)
            .fetch()
            .associate { it.value1()!! to ProgramOpener(it.value2() ?: it.value3()!!, it.value3()!!, it.value4()) }
    }

    // 프로그램 id로 묶은 집계 한 번(쪽마다). 셈의 규칙은 활동의 공개 목록과 같다(RecruitmentConditions)
    override fun findActivityStats(
        ids: Collection<ProgramId>,
        now: LocalDateTime,
    ): Map<ProgramId, ProgramActivityStats> {
        if (ids.isEmpty()) return emptyMap()
        val counts = CountFields(now)
        val latest = max(RecruitmentConditions.referenceDate).`as`("latest")
        return dslContext.select(ACTIVITIES.PROGRAM_ID, counts.open, counts.upcoming, counts.closed, latest)
            .from(ACTIVITIES)
            .where(ACTIVITIES.PROGRAM_ID.`in`(ids))
            .groupBy(ACTIVITIES.PROGRAM_ID)
            .fetch()
            .associate { record ->
                record.get(ACTIVITIES.PROGRAM_ID)!! to ProgramActivityStats(counts.of(record), record.get(latest))
            }
    }

    override fun countActivities(scope: ProgramScope, now: LocalDateTime): ActivityCounts {
        val counts = CountFields(now)
        return counts.of(
            dslContext.select(counts.open, counts.upcoming, counts.closed)
                .from(ACTIVITIES)
                .where(
                    ACTIVITIES.PROGRAM_ID.`in`(
                        select(PROGRAMS.ID).from(PROGRAMS).where(of(scope, now)).and(ProgramListing.listed()),
                    ),
                )
                .and(if (scope is ProgramScope.InRegion) inRegion(scope.code) else noCondition())
                .fetchSingle(),
        )
    }

    override fun countByTag(): Map<TagId, Int> = dslContext.select(PROGRAM_TAGS.TAG_ID, count())
        .from(PROGRAM_TAGS)
        .join(PROGRAMS).on(PROGRAMS.ID.eq(PROGRAM_TAGS.PROGRAM_ID))
        .where(ProgramListing.listed())
        .groupBy(PROGRAM_TAGS.TAG_ID)
        .fetch()
        .associate { it.value1()!! to it.value2() }

    // 발견 목록의 대표 회차와 같은 창(RecruitmentConditions.listed)의 활동이 있는 프로그램을 세고, 그 가운데 모집 중 · 예정인 것을 따로 센다
    override fun countDiscoverByTag(now: LocalDateTime): Map<TagId, DiscoverFieldCounts> {
        val recruitingProgram =
            exists(selectOne().from(ACTIVITIES).where(ACTIVITIES.PROGRAM_ID.eq(PROGRAMS.ID)).and(recruiting(now)))
        return dslContext.select(PROGRAM_TAGS.TAG_ID, count(), count().filterWhere(recruitingProgram))
            .from(PROGRAM_TAGS)
            .join(PROGRAMS).on(PROGRAMS.ID.eq(PROGRAM_TAGS.PROGRAM_ID))
            .where(ProgramListing.listed())
            .and(
                exists(
                    selectOne().from(ACTIVITIES)
                        .where(ACTIVITIES.PROGRAM_ID.eq(PROGRAMS.ID))
                        .and(RecruitmentConditions.listed(now)),
                ),
            )
            .groupBy(PROGRAM_TAGS.TAG_ID)
            .fetch()
            .associate { it.value1()!! to DiscoverFieldCounts(it.value2(), it.value3()) }
    }

    override fun findRecruitingOrganizations(
        tagId: TagId?,
        now: LocalDateTime,
        offset: Long,
        limit: Int,
    ): List<RecruitingOrganization> = dslContext
        .select(ORGANIZATIONS.ID, count(), countDistinct(PROGRAMS.ID))
        .from(ACTIVITIES)
        .join(PROGRAMS).on(PROGRAMS.ID.eq(ACTIVITIES.PROGRAM_ID))
        .join(ORGANIZATIONS).on(ORGANIZATIONS.ID.eq(PROGRAMS.ORGANIZATION_ID))
        .where(recruitingListed(tagId, now))
        .groupBy(ORGANIZATIONS.ID, ORGANIZATIONS.NAME)
        .orderBy(count().desc(), ORGANIZATIONS.NAME, ORGANIZATIONS.ID)
        .limit(limit)
        .offset(offset)
        .fetch { RecruitingOrganization(it.value1()!!, it.value2(), it.value3()) }

    override fun countRecruitingOrganizations(tagId: TagId?, now: LocalDateTime): Int = dslContext
        .select(countDistinct(PROGRAMS.ORGANIZATION_ID))
        .from(ACTIVITIES)
        .join(PROGRAMS).on(PROGRAMS.ID.eq(ACTIVITIES.PROGRAM_ID))
        .where(recruitingListed(tagId, now))
        .and(PROGRAMS.ORGANIZATION_ID.isNotNull)
        .fetchSingle()
        .value1()

    // 모집 중이거나 모집 예정인 활동
    private fun recruiting(now: LocalDateTime): Condition =
        RecruitmentConditions.open(now).or(RecruitmentConditions.upcoming(now))

    // 공개 프로그램의 모집 중이거나 모집 예정인 활동(tagId가 있으면 그 태그를 붙인 프로그램만)
    private fun recruitingListed(tagId: TagId?, now: LocalDateTime): Condition = recruiting(now)
        .and(ProgramListing.listed())
        .and(
            tagId?.let {
                exists(
                    selectOne().from(
                        PROGRAM_TAGS,
                    ).where(PROGRAM_TAGS.PROGRAM_ID.eq(PROGRAMS.ID)).and(PROGRAM_TAGS.TAG_ID.eq(it)),
                )
            } ?: noCondition(),
        )

    // 모집 중·모집 예정·그 밖(지난 3년 안)의 수를 세는 칸과 그 칸으로 읽기
    private class CountFields(now: LocalDateTime) {
        val open: Field<Int> = count().filterWhere(RecruitmentConditions.open(now)).`as`("open")
        val upcoming: Field<Int> = count().filterWhere(RecruitmentConditions.upcoming(now)).`as`("upcoming")
        val closed: Field<Int> = count().filterWhere(RecruitmentConditions.closedListed(now)).`as`("closed")

        fun of(record: Record) = ActivityCounts(record.get(open), record.get(upcoming), record.get(closed))
    }

    // 그 프로그램의 활동 기준일 가운데 가장 늦은 날(활동이 없으면 null). 조직별 목록의 순서에 쓴다
    private fun latestActivityDate() = field(
        select(max(RecruitmentConditions.referenceDate))
            .from(ACTIVITIES)
            .where(ACTIVITIES.PROGRAM_ID.eq(PROGRAMS.ID)),
    )

    override fun create(program: Program, at: OffsetDateTime) {
        translated(program) {
            dslContext.insertInto(PROGRAMS)
                .set(PROGRAMS.ID, program.id)
                .set(values(program))
                .set(PROGRAMS.CREATED_AT, at)
                .set(PROGRAMS.UPDATED_AT, at)
                .execute()
            insertTags(program)
        }
    }

    override fun update(program: Program, at: OffsetDateTime) {
        translated(program) {
            dslContext.update(PROGRAMS)
                .set(values(program))
                .set(PROGRAMS.UPDATED_AT, at)
                .where(PROGRAMS.ID.eq(program.id))
                .execute()
            // 붙일 태그 행을 먼저 잡아 둔다(for key share). 잡지 않으면 계속 붙여 둘 태그를 다른 요청이 지우려 할 때 서로를 기다린다:
            // 태그 지우기는 태그 행을 잡은 채 지워지는 중인 program_tags 행을 기다리고, 이쪽은 다시 넣으며 그 태그 행을 기다린다
            // (교착, 확인함). 먼저 잡으면 태그 지우기가 이 고치기를 기다렸다가 409로 끝난다
            dslContext.select(TAGS.ID).from(TAGS).where(TAGS.ID.`in`(program.tagIds)).forKeyShare().fetch()
            dslContext.deleteFrom(PROGRAM_TAGS).where(PROGRAM_TAGS.PROGRAM_ID.eq(program.id)).execute()
            insertTags(program)
        }
    }

    override fun delete(id: ProgramId): Boolean = try {
        dslContext.deleteFrom(PROGRAMS).where(PROGRAMS.ID.eq(id)).execute() == 1
    } catch (e: DataIntegrityViolationException) {
        if (constraintOf(e) != ACTIVITY_KEY) throw e
        throw ConflictException(
            "활동이 있는 프로그램은 지울 수 없습니다. 활동을 먼저 옮기거나 지워 주세요",
            "Program has activities: $id",
            "HAS_ACTIVITIES",
        )
    }

    private fun of(scope: ProgramScope, now: LocalDateTime): Condition = when (scope) {
        ProgramScope.All -> noCondition()

        is ProgramScope.InOrganization -> PROGRAMS.ORGANIZATION_ID.eq(scope.organizationId)

        is ProgramScope.InRegion -> exists(
            selectOne().from(ACTIVITIES)
                .where(ACTIVITIES.PROGRAM_ID.eq(PROGRAMS.ID))
                .and(RecruitmentConditions.listed(now))
                .and(inRegion(scope.code)),
        )

        is ProgramScope.InField -> exists(
            selectOne().from(PROGRAM_TAGS)
                .where(PROGRAM_TAGS.PROGRAM_ID.eq(PROGRAMS.ID))
                .and(PROGRAM_TAGS.TAG_ID.eq(scope.tagId)),
        )
    }

    // 활동(ACTIVITIES 행)의 위치 가운데 하나가 그 시 · 도다(#106). 위치는 활동 목록의 지역 거르기와 같은 뷰 activity_locations(지역 색인):
    // 기본 장소, 구분 항목이 덮어쓴 장소, 기본 장소가 없으면 일정 장소
    private fun inRegion(code: String): Condition =
        ActivityLocationConditions.region(ActivityLocationFilter(regions = listOf(Region(code, null))))

    // 프로그램 행들에 붙인 태그를 한 번에 읽어 붙인 순서(position)대로 얹는다. 행의 순서는 그대로 둔다
    private fun programs(records: List<ProgramsRecord>): List<Program> {
        if (records.isEmpty()) return emptyList()
        val tagIds: Map<ProgramId, List<TagId>> = dslContext
            .select(PROGRAM_TAGS.PROGRAM_ID, PROGRAM_TAGS.TAG_ID)
            .from(PROGRAM_TAGS)
            .where(PROGRAM_TAGS.PROGRAM_ID.`in`(records.map { it.id }))
            .orderBy(PROGRAM_TAGS.POSITION)
            .fetchGroups({ it.value1()!! }, { it.value2()!! })
        return records.map { it.toProgram(tagIds[it.id].orEmpty()) }
    }

    // 붙인 순서가 position(0부터)이다
    private fun insertTags(program: Program) {
        program.tagIds.forEachIndexed { position, tagId ->
            dslContext.insertInto(PROGRAM_TAGS)
                .set(PROGRAM_TAGS.PROGRAM_ID, program.id)
                .set(PROGRAM_TAGS.TAG_ID, tagId)
                .set(PROGRAM_TAGS.POSITION, position)
                .execute()
        }
    }

    // 만들기·고치기가 함께 쓰는 값(id·시각 밖의 모든 칸). 커버·로고는 주소와 크기 세 칸을 함께 채우거나 함께 비운다
    private fun values(program: Program): Map<Field<*>, Any?> = mapOf(
        PROGRAMS.ORGANIZATION_ID to program.organizationId,
        PROGRAMS.NAME to program.name,
        PROGRAMS.KIND to program.kind.name,
        PROGRAMS.DESCRIPTION to program.description,
        PROGRAMS.BRAND_COLOR to program.brandColor,
        PROGRAMS.COVER_URL to program.cover?.url,
        PROGRAMS.COVER_WIDTH to program.cover?.width,
        PROGRAMS.COVER_HEIGHT to program.cover?.height,
        PROGRAMS.LOGO_URL to program.logo?.url,
        PROGRAMS.LOGO_WIDTH to program.logo?.width,
        PROGRAMS.LOGO_HEIGHT to program.logo?.height,
        PROGRAMS.WEBSITE_URL to program.websiteUrl,
        PROGRAMS.OPENED_BY to program.openedBy,
        PROGRAMS.VISIBILITY to program.visibility.name,
        PROGRAMS.HIDDEN_AT to program.hiddenAt,
        PROGRAMS.RECOMMENDED_FOR to program.intro.recommendedFor.toTypedArray(),
        PROGRAMS.GOOD_TO_KNOW to program.intro.goodToKnow.toTypedArray(),
        PROGRAMS.TAKEAWAYS to program.intro.takeaways.toTypedArray(),
    )

    private fun translated(program: Program, write: () -> Unit) = try {
        write()
    } catch (e: DataIntegrityViolationException) {
        throw when (constraintOf(e)) {
            ORGANIZATION_KEY -> InvalidInputException(
                "조직을 찾을 수 없습니다",
                "Organization not found: ${program.organizationId}",
                cause = e,
            )

            TAG_KEY -> InvalidInputException("태그를 찾을 수 없습니다", "Tag not found in ${program.tagIds}", cause = e)

            NAME_KEY -> ConflictException(
                "이 조직에 같은 이름의 프로그램이 이미 있습니다",
                "Program name taken: ${program.organizationId} ${program.name}",
                "PROGRAM_NAME_TAKEN",
            )

            OPENER_NAME_KEY -> ConflictException(
                "같은 이름으로 연 프로그램이 이미 있습니다",
                "Program name taken by opener: ${program.openedBy} ${program.name}",
                "PROGRAM_NAME_TAKEN",
            )

            else -> e
        }
    }

    private fun ProgramsRecord.toProgram(tagIds: List<TagId>) = Program(
        id = id!!,
        organizationId = organizationId,
        name = name!!,
        kind = ProgramKind.valueOf(kind!!),
        description = description,
        brandColor = brandColor,
        cover = coverUrl?.let { ProgramImage(it, coverWidth!!, coverHeight!!) },
        logo = logoUrl?.let { ProgramImage(it, logoWidth!!, logoHeight!!) },
        websiteUrl = websiteUrl,
        tagIds = tagIds,
        openedBy = openedBy,
        visibility = ProgramVisibility.valueOf(visibility!!),
        hiddenAt = hiddenAt?.withOffsetSameInstant(ZoneOffset.UTC),
        intro = ProgramIntro(
            recommendedFor!!.map { it!! },
            goodToKnow!!.map { it!! },
            takeaways!!.map { it!! },
        ),
    )

    private companion object {
        const val ORGANIZATION_KEY = "programs_organization_id_fkey"
        const val TAG_KEY = "program_tags_tag_id_fkey"
        const val NAME_KEY = "programs_organization_name_key"
        const val OPENER_NAME_KEY = "programs_opener_name_key" // 사용자가 연 프로그램의 이름(V34)
        const val ACTIVITY_KEY = "activities_program_id_fkey" // 활동이 프로그램을 가리키는 외래 키(V23)
    }
}
