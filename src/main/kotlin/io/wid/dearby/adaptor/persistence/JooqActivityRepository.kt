package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ActivitiesRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.ActivitySchedulesRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.ActivityTrackGroupsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.ActivityTracksRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_LOCATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULE_GROUPS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULE_GROUP_TRACKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULE_STATUS_OPTIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SELECTION_STAGES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACK_GROUPS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAM_TAGS
import io.wid.dearby.application.activity.ActivityBrowseFilter
import io.wid.dearby.application.activity.ActivityLocationFilter
import io.wid.dearby.application.activity.ActivitySummary
import io.wid.dearby.application.activity.DiscoverPosition
import io.wid.dearby.application.activity.DiscoverRow
import io.wid.dearby.application.activity.RegionActivityCounts
import io.wid.dearby.application.activity.TrackGroupSummary
import io.wid.dearby.application.activity.TrackSummary
import io.wid.dearby.application.activity.required.ActivityRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.CollectionSource
import io.wid.dearby.domain.activity.JoinMode
import io.wid.dearby.domain.activity.Joining
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.activity.Repeat
import io.wid.dearby.domain.activity.RepeatFrequency
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.ScheduleGroup
import io.wid.dearby.domain.activity.ScheduleGroupId
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.StageDefinition
import io.wid.dearby.domain.activity.StageRef
import io.wid.dearby.domain.activity.StageRole
import io.wid.dearby.domain.activity.StatusKind
import io.wid.dearby.domain.activity.StatusOption
import io.wid.dearby.domain.activity.Track
import io.wid.dearby.domain.activity.TrackGroup
import io.wid.dearby.domain.activity.TrackGroupIcon
import io.wid.dearby.domain.activity.TrackGroupId
import io.wid.dearby.domain.activity.TrackGroupLabel
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.activity.TrackMode
import io.wid.dearby.domain.activity.TrackOverrides
import io.wid.dearby.domain.activity.TrackTarget
import io.wid.dearby.domain.activity.withExceptions
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.region.Region
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Table
import org.jooq.impl.DSL.case_
import org.jooq.impl.DSL.count
import org.jooq.impl.DSL.countDistinct
import org.jooq.impl.DSL.exists
import org.jooq.impl.DSL.field
import org.jooq.impl.DSL.inline
import org.jooq.impl.DSL.name
import org.jooq.impl.DSL.noCondition
import org.jooq.impl.DSL.partitionBy
import org.jooq.impl.DSL.row
import org.jooq.impl.DSL.rowNumber
import org.jooq.impl.DSL.select
import org.jooq.impl.DSL.selectOne
import org.jooq.impl.SQLDataType
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 활동과 그 일정·상태 선택지(activities·activity_schedules·activity_schedule_status_options), 구분 묶음과 항목
// (activity_track_groups·activity_tracks, #96), 선발 단계(activity_selection_stages). 일정은 일정그룹(activity_schedule_groups)에
// 딸리고 그룹에 붙인 항목은 activity_schedule_group_tracks에 있다(V57).
// 외래 키(프로그램)와 같은 프로그램 안 같은 이름(유일 색인) 위반은 제약 이름으로 가려 도메인 오류로 바꾼다.
// 고치기는 일정·선택지·묶음·항목 행을 지우고 다시 넣지 않는다: id가 같은 행은 그대로 두고 값만 고쳐(upsert) 그 행을 가리키는
// 다른 표의 행(뒤 이슈의 내 활동 단계 기록·고른 구분)이 남게 한다. 여러 테이블에 쓰는 일은 ActivityService의 트랜잭션 안에서 돈다.
// 딸린 행이 가리키는 곳은 이 활동 안(일정 → 그룹 → 활동, 그룹 → 항목 → 묶음 → 활동, 일정 → 단계)뿐이라 활동 행 잠금 하나로
// 차례가 정해진다. 조회는 여러 번에 나눠 읽으므로 부르는 쪽이 한 시점의 DB를 보게 한다(ActivityService)
@Repository
@Suppress("TooManyFunctions") // 함수 하나가 쿼리 하나다
class JooqActivityRepository(private val dslContext: DSLContext) : ActivityRepository {

    private val activitySchedules = ActivitySchedules(dslContext)

    override fun findByIds(ids: Collection<ActivityId>): List<Activity> =
        activities(dslContext.selectFrom(ACTIVITIES).where(ACTIVITIES.ID.`in`(ids)).fetch())

    override fun findForUpdate(id: ActivityId): Activity? =
        activities(dslContext.selectFrom(ACTIVITIES).where(ACTIVITIES.ID.eq(id)).forUpdate().fetch()).singleOrNull()

    override fun findForNoKeyUpdate(id: ActivityId): Activity? = activities(
        dslContext.selectFrom(ACTIVITIES).where(ACTIVITIES.ID.eq(id)).forNoKeyUpdate().fetch(),
    ).singleOrNull()

    override fun findForKeyShare(id: ActivityId): Activity? =
        activities(dslContext.selectFrom(ACTIVITIES).where(ACTIVITIES.ID.eq(id)).forKeyShare().fetch()).singleOrNull()

    // 일정 → 일정그룹 → 활동
    override fun findIdBySchedule(scheduleId: ScheduleId): ActivityId? = dslContext
        .select(ACTIVITY_SCHEDULE_GROUPS.ACTIVITY_ID)
        .from(ACTIVITY_SCHEDULES)
        .join(ACTIVITY_SCHEDULE_GROUPS).on(ACTIVITY_SCHEDULE_GROUPS.ID.eq(ACTIVITY_SCHEDULES.GROUP_ID))
        .where(ACTIVITY_SCHEDULES.ID.eq(scheduleId))
        .fetchOne()
        ?.value1()

    // 만든 시각이 같으면 id 순이라 쪽을 넘겨도 순서가 흔들리지 않는다
    override fun findPage(programId: ProgramId, offset: Long, limit: Int): List<Activity> = activities(
        dslContext.selectFrom(ACTIVITIES)
            .where(ACTIVITIES.PROGRAM_ID.eq(programId))
            .orderBy(ACTIVITIES.CREATED_AT.desc(), ACTIVITIES.ID.desc())
            .limit(limit)
            .offset(offset)
            .fetch(),
    )

    override fun count(programId: ProgramId): Int =
        dslContext.fetchCount(ACTIVITIES, ACTIVITIES.PROGRAM_ID.eq(programId))

    // 공개 목록(#97). 묶음 순서 OPEN → UPCOMING → CLOSED. 묶음 안에서 OPEN은 마감 날짜, UPCOMING은 시작 날짜 오름차순, CLOSED는
    // 기준일 내림차순(날짜가 없으면 끝)이다. 같은 날짜 안에서는 프로그램끼리 붙이고(시안 ① "같은 날짜 안에서는 프로그램끼리 붙습니다")
    // 그다음 시각(모르면 23:59·00:00), 마지막으로 id라 쪽을 넘겨도 순서가 흔들리지 않는다
    override fun findSummaries(
        status: RecruitmentStatus?,
        programId: ProgramId?,
        now: LocalDateTime,
        offset: Long,
        limit: Int,
        filter: ActivityBrowseFilter,
    ): List<ActivitySummary> {
        val open = RecruitmentConditions.open(now)
        val upcoming = RecruitmentConditions.upcoming(now)
        // 반경 거르기면 가장 가까운 위치까지의 거리를 함께 읽고, 거리 순(sort=distance)이면 그것을 첫 순서로 둔다(지역 색인)
        val distance = filter.location.near?.let { ActivityLocationConditions.distance(it.center) }
            ?: inline(null, SQLDataType.DOUBLE)
        val byStatus = listOf(
            case_().`when`(open, inline(0)).`when`(upcoming, inline(1)).otherwise(inline(2)).asc(),
            case_().`when`(open, ACTIVITIES.RECRUIT_TO_DATE).`when`(upcoming, ACTIVITIES.RECRUIT_FROM_DATE).asc(),
            case_().`when`(
                RecruitmentConditions.closed(now),
                RecruitmentConditions.referenceDate,
            ).desc().nullsLast(),
            ACTIVITIES.PROGRAM_ID.asc(),
            case_().`when`(open, RecruitmentConditions.endTime).`when`(upcoming, RecruitmentConditions.startTime).asc(),
            ACTIVITIES.ID.asc(),
        )
        val records = dslContext.select(ACTIVITIES.asterisk(), distance.`as`(DISTANCE))
            .from(ACTIVITIES)
            .where(summaryCondition(status, programId, now, filter))
            .orderBy(if (filter.location.sortByDistance) listOf(DISTANCE.asc()) + byStatus else byStatus)
            .limit(limit)
            .offset(offset)
            .fetch()
        val distances = records.associate { it.get(ACTIVITIES.ID) to it.get(DISTANCE) }
        return summaries(records.map { it.into(ACTIVITIES) }).map { it.copy(distanceMeters = distances[it.id]) }
    }

    override fun countSummaries(
        status: RecruitmentStatus?,
        programId: ProgramId?,
        now: LocalDateTime,
        filter: ActivityBrowseFilter,
    ): Int = dslContext.fetchCount(ACTIVITIES, summaryCondition(status, programId, now, filter))

    override fun findDiscoverRows(
        status: RecruitmentStatus?,
        tagId: UUID?,
        now: LocalDateTime,
        after: DiscoverPosition?,
        limit: Int,
        location: ActivityLocationFilter,
    ): List<DiscoverRow> {
        val representatives = representatives(tagId, now, location)
        // 거리 순이면 (지난 시리즈인지, 거리, 묶음, 기준 시각, id), 아니면 (묶음, 기준 시각, id). 커서도 같은 칸을 견준다.
        // 거리 순에서도 모집 중 · 예정을 한데 묶어 거리 순으로 먼저 내고 지난 시리즈는 그 뒤에 거리 순으로 둔다(2026-11-24, 계약 순서
        // "모집 중 → 모집 예정 → 지난 시리즈". 지난 줄이 나오면 그 뒤는 모두 지난 줄이다)
        val byDistance = location.sortByDistance
        val past = case_().`when`(BUCKET.eq(PAST_BUCKET), inline(1)).otherwise(inline(0))
        val positions = dslContext.select(REPRESENTATIVE_ID, BUCKET, SORT_AT, DISTANCE)
            .from(representatives)
            .where(discoverCondition(status))
            .and(
                after?.let {
                    if (byDistance) {
                        row(past, DISTANCE, BUCKET, SORT_AT, REPRESENTATIVE_ID).gt(
                            if (it.bucket == PAST_BUCKET) 1 else 0,
                            checkNotNull(it.distanceMeters),
                            it.bucket,
                            it.sortAt,
                            it.activityId,
                        )
                    } else {
                        row(BUCKET, SORT_AT, REPRESENTATIVE_ID).gt(it.bucket, it.sortAt, it.activityId)
                    }
                }
                    ?: noCondition(),
            )
            .orderBy(
                if (byDistance) {
                    listOf(past, DISTANCE, BUCKET, SORT_AT, REPRESENTATIVE_ID)
                } else {
                    listOf(BUCKET, SORT_AT, REPRESENTATIVE_ID)
                },
            )
            .limit(limit)
            .fetch { DiscoverPosition(it.value2()!!, it.value3()!!, it.value1()!!, it.value4()) }
        val records = dslContext.selectFrom(ACTIVITIES).where(
            ACTIVITIES.ID.`in`(
                positions.map {
                    it.activityId
                },
            ),
        ).fetch()
        val summaries = summaries(records).associateBy { it.id }
        return positions.mapNotNull { position ->
            summaries[position.activityId]?.let {
                DiscoverRow(
                    it.copy(distanceMeters = position.distanceMeters),
                    position.takeIf { byDistance } ?: position.copy(distanceMeters = null),
                )
            }
        }
    }

    override fun countDiscoverRows(
        status: RecruitmentStatus?,
        tagId: UUID?,
        now: LocalDateTime,
        location: ActivityLocationFilter,
    ): Int = dslContext.fetchCount(
        dslContext.selectOne().from(representatives(tagId, now, location)).where(discoverCondition(status)),
    )

    // 지역 목록의 활동 수(지역 색인): 공개 목록에 나오는 활동(findSummaries의 기본 조건)을 위치의 시 · 도, 시 · 도 + 시 · 군 · 구로 묶어
    // 활동 수를 센다(한 활동의 위치가 한 지역에 여럿이어도 하나). 온라인은 따로 센다. 시 · 군 · 구와 온라인은 그 활동이 딸린 프로그램 수도
    // 함께 센다: 발견 목록의 대표 회차도 같은 창(RecruitmentConditions.listed) · 같은 위치 조건에서 고르므로 그 region의 발견 목록 줄 수와 같다
    override fun countByRegion(now: LocalDateTime): RegionActivityCounts {
        val listed = summaryCondition(null, null, now, ActivityBrowseFilter.PUBLIC)
        val locations = ACTIVITY_LOCATIONS
        val provinces = dslContext.select(locations.REGION_CODE, countDistinct(locations.ACTIVITY_ID))
            .from(locations)
            .join(ACTIVITIES).on(ACTIVITIES.ID.eq(locations.ACTIVITY_ID))
            .where(listed)
            .and(locations.REGION_CODE.isNotNull)
            .groupBy(locations.REGION_CODE)
            .fetchMap({ it.value1()!! }, { it.value2()!! })
        val cities = dslContext.select(
            locations.REGION_CODE,
            locations.REGION_CITY,
            countDistinct(locations.ACTIVITY_ID),
            countDistinct(ACTIVITIES.PROGRAM_ID),
        )
            .from(locations)
            .join(ACTIVITIES).on(ACTIVITIES.ID.eq(locations.ACTIVITY_ID))
            .where(listed)
            .and(locations.REGION_CODE.isNotNull)
            .and(locations.REGION_CITY.isNotNull)
            .groupBy(locations.REGION_CODE, locations.REGION_CITY)
            .fetch()
        val online = dslContext.select(count(), countDistinct(ACTIVITIES.PROGRAM_ID))
            .from(ACTIVITIES)
            .where(listed.and(ActivityLocationConditions.online()))
            .fetchSingle()
        return RegionActivityCounts(
            provinces,
            cities.associate { Region(it.value1()!!, it.value2()) to it.value3()!! },
            online.value1()!!,
            cities.associate { Region(it.value1()!!, it.value2()) to it.value4()!! },
            online.value2()!!,
        )
    }

    // 공개 프로그램마다 대표 회차 하나: 공개 목록 창 안의 활동(모집 중 · 모집 예정 · 지난 3년 안의 지난 활동, RecruitmentConditions.listed)을
    // 프로그램 안에서 (묶음, 정렬 값, id) 순으로 줄 세운 첫째. 묶음은 0 모집 중 · 1 모집 예정 · 2 지난 시리즈(2026-11-24)다.
    // 그래서 모집 중인 회차가 있으면 모집 중, 없으면 모집 예정, 그것도 없으면 가장 최근 기수가 대표다(맞춤 대기열의 대표 고르기와 같은 순서).
    // 위치 조건이 있으면 그 조건에 맞는 활동 가운데서 고르고, 반경 거르기면 대표 회차의 거리(DISTANCE)를 함께 낸다(지역 색인)
    private fun representatives(tagId: UUID?, now: LocalDateTime, location: ActivityLocationFilter): Table<*> {
        val open = RecruitmentConditions.open(now)
        val upcoming = RecruitmentConditions.upcoming(now)
        val bucket = case_().`when`(open, inline(0)).`when`(upcoming, inline(1)).otherwise(inline(PAST_BUCKET))
        val sortAt = case_().`when`(open, RecruitmentConditions.end)
            .`when`(upcoming, RecruitmentConditions.start)
            .otherwise(PAST_SORT_AT)
        val listedProgram = exists(
            selectOne().from(PROGRAMS)
                .where(PROGRAMS.ID.eq(ACTIVITIES.PROGRAM_ID))
                .and(ProgramListing.listed())
                .and(
                    tagId?.let {
                        exists(
                            selectOne().from(PROGRAM_TAGS)
                                .where(PROGRAM_TAGS.PROGRAM_ID.eq(PROGRAMS.ID))
                                .and(PROGRAM_TAGS.TAG_ID.eq(it)),
                        )
                    } ?: noCondition(),
                ),
        )
        val distance = location.near?.let { ActivityLocationConditions.distance(it.center) }
            ?: inline(null, SQLDataType.DOUBLE)
        val ranked = dslContext.select(
            ACTIVITIES.ID.`as`(REPRESENTATIVE_ID),
            bucket.`as`(BUCKET),
            sortAt.`as`(SORT_AT),
            distance.`as`(DISTANCE),
            rowNumber().over(partitionBy(ACTIVITIES.PROGRAM_ID).orderBy(bucket, sortAt, ACTIVITIES.ID)).`as`(RANK),
        )
            .from(ACTIVITIES)
            .where(RecruitmentConditions.listed(now))
            .and(listedProgram)
            .and(ActivityLocationConditions.of(location))
            .asTable("ranked")
        return dslContext.select(
            REPRESENTATIVE_ID,
            BUCKET,
            SORT_AT,
            DISTANCE,
        ).from(ranked).where(RANK.eq(1)).asTable("representatives")
    }

    private fun discoverCondition(status: RecruitmentStatus?): Condition = when (status) {
        RecruitmentStatus.OPEN -> BUCKET.eq(0)
        RecruitmentStatus.UPCOMING -> BUCKET.eq(1)
        RecruitmentStatus.CLOSED -> BUCKET.eq(PAST_BUCKET)
        null -> noCondition()
    }

    // status가 null이면 세 묶음 모두(CLOSED는 지난 3년 안만)
    // 운영자용 조건(#182): includeClosed면 CLOSED에 3년 한도를 두지 않고, query는 활동 이름, filter.programs는 programId 없이 부를 때 프로그램 조건
    private fun summaryCondition(
        status: RecruitmentStatus?,
        programId: ProgramId?,
        now: LocalDateTime,
        filter: ActivityBrowseFilter,
    ): Condition {
        val closed = if (filter.includeClosed) {
            RecruitmentConditions.closed(
                now,
            )
        } else {
            RecruitmentConditions.closedListed(now)
        }
        val byStatus = when (status) {
            RecruitmentStatus.CLOSED -> closed
            null -> RecruitmentConditions.open(now).or(RecruitmentConditions.upcoming(now)).or(closed)
            else -> RecruitmentConditions.of(status, now)
        }.and(filter.query?.let { query(it, filter.queryProgramName) } ?: noCondition())
            .and(ActivityLocationConditions.of(filter.location))
        // 공개 범위와 숨김(#117, ProgramListing): 홈 목록은 발견에 나오는 프로그램(PUBLIC)의 활동만 준다. 프로그램 화면(programId)은
        // 그 프로그램이 부르는 사람에게 열리는지 서비스가 먼저 보므로(ActivityService.browse) 여기서는 거르지 않는다
        return if (programId == null) {
            byStatus.and(
                exists(
                    selectOne().from(
                        PROGRAMS,
                    ).where(PROGRAMS.ID.eq(ACTIVITIES.PROGRAM_ID)).and(ProgramListing.filtered(filter.programs)),
                ),
            )
        } else {
            byStatus.and(ACTIVITIES.PROGRAM_ID.eq(programId))
        }
    }

    // 이름 검색: 활동 이름, programName이면 그 활동이 딸린 프로그램(시리즈)의 이름에서도 찾는다(지난 활동 추가의 검색)
    private fun query(text: String, programName: Boolean): Condition {
        val byName = ACTIVITIES.NAME.containsIgnoreCase(text)
        if (!programName) return byName
        return byName.or(
            exists(
                selectOne().from(PROGRAMS)
                    .where(PROGRAMS.ID.eq(ACTIVITIES.PROGRAM_ID))
                    .and(PROGRAMS.NAME.containsIgnoreCase(text)),
            ),
        )
    }

    // 목록 행에 쓰는 활동의 일부: 활동 행, 구분 묶음, 항목(이름과 덮어쓴 장소)만 읽는다. 일정·선택지는 읽지 않는다.
    // 딸린 표는 activities()처럼 활동 id만 바인드한다. 읽기 모양이라 Activity의 규칙을 다시 보지 않는다
    private fun summaries(records: List<ActivitiesRecord>): List<ActivitySummary> {
        if (records.isEmpty()) return emptyList()
        val activityIds = records.map { it.id!! }
        val tracks: Map<TrackGroupId, List<TrackSummary>> = dslContext.selectFrom(ACTIVITY_TRACKS)
            .where(ACTIVITY_TRACKS.GROUP_ID.`in`(groupsOf(activityIds)))
            .orderBy(ACTIVITY_TRACKS.POSITION)
            .fetchGroups({ it.groupId!! }, { TrackSummary(it.id!!, it.name!!, it.place()) })
        val groups = dslContext.selectFrom(ACTIVITY_TRACK_GROUPS)
            .where(ACTIVITY_TRACK_GROUPS.ACTIVITY_ID.`in`(activityIds))
            .orderBy(ACTIVITY_TRACK_GROUPS.POSITION)
            .fetch()
            .groupBy({ it.activityId!! }) {
                TrackGroupSummary(
                    it.id!!,
                    TrackGroupLabel.valueOf(it.label!!),
                    it.name!!,
                    it.icon?.let(TrackGroupIcon::valueOf),
                    tracks[it.id].orEmpty(),
                )
            }
        return records.map {
            ActivitySummary(
                it.id!!,
                it.programId!!,
                it.name!!,
                it.recruitment(),
                it.period(),
                it.place(),
                groups[it.id].orEmpty(),
                JoinMode.valueOf(it.joinMode!!),
                it.capacity,
                it.closedAt?.withOffsetSameInstant(ZoneOffset.UTC),
                it.description,
                it.descriptionSourceUrl,
            )
        }
    }

    override fun create(activity: Activity, at: OffsetDateTime) {
        translated(activity) {
            dslContext.insertInto(ACTIVITIES)
                .set(ACTIVITIES.ID, activity.id)
                .set(values(activity))
                .set(ACTIVITIES.CREATED_AT, at)
                .set(ACTIVITIES.UPDATED_AT, at)
                .execute()
            saveTrackGroups(activity)
            activitySchedules.save(activity)
        }
    }

    // 차례: 값 고치기 → 빠진 선택지 지우기 → 묶음·항목 → 단계 → 일정그룹·붙인 항목·일정 → 빠진 일정·그룹·단계·항목·묶음 지우기.
    // 항목과 단계를 일정보다 먼저 넣고 나중에 지우는 것은 그룹과 일정이 그것들을 가리키기 때문이다
    override fun update(activity: Activity, at: OffsetDateTime) {
        translated(activity) {
            dslContext.update(ACTIVITIES)
                .set(values(activity))
                .set(ACTIVITIES.UPDATED_AT, at)
                .where(ACTIVITIES.ID.eq(activity.id))
                .execute()
            val tracks = activity.trackGroups.flatMap { it.tracks }
            activitySchedules.deleteMissingOptions(activity)
            saveTrackGroups(activity)
            activitySchedules.save(activity)
            activitySchedules.deleteMissing(activity)
            dslContext.deleteFrom(ACTIVITY_TRACKS)
                .where(
                    ACTIVITY_TRACKS.GROUP_ID.`in`(groupsOf(listOf(activity.id))),
                    ACTIVITY_TRACKS.ID.notIn(tracks.map { it.id }),
                )
                .execute()
            dslContext.deleteFrom(ACTIVITY_TRACK_GROUPS)
                .where(
                    ACTIVITY_TRACK_GROUPS.ACTIVITY_ID.eq(activity.id),
                    ACTIVITY_TRACK_GROUPS.ID.notIn(activity.trackGroups.map { it.id }),
                )
                .execute()
        }
    }

    override fun saveCollectionSource(
        id: ActivityId,
        source: CollectionSource?,
        scheduleSourceUrls: Map<ScheduleId, String>,
    ) {
        if (source != null) {
            dslContext.update(ACTIVITIES)
                .set(ACTIVITIES.COLLECTED_SOURCE_URL, source.sourceUrl)
                .set(ACTIVITIES.COLLECTED_AT, source.collectedAt)
                .where(ACTIVITIES.ID.eq(id))
                .execute()
        }
        scheduleSourceUrls.forEach { (scheduleId, url) ->
            dslContext.update(ACTIVITY_SCHEDULES)
                .set(ACTIVITY_SCHEDULES.SOURCE_URL, url)
                .where(ACTIVITY_SCHEDULES.ID.eq(scheduleId), ACTIVITY_SCHEDULES.GROUP_ID.`in`(scheduleGroupsOf(id)))
                .execute()
        }
    }

    private fun scheduleGroupsOf(id: ActivityId) = select(ACTIVITY_SCHEDULE_GROUPS.ID)
        .from(ACTIVITY_SCHEDULE_GROUPS)
        .where(ACTIVITY_SCHEDULE_GROUPS.ACTIVITY_ID.eq(id))

    // 참가 기록이 있으면(activity_participations의 외래 키, #104) 지우지 않는다. 그 외래 키의 이름만 알고 참가 도메인은 모른다
    override fun delete(id: ActivityId): Boolean = try {
        dslContext.deleteFrom(ACTIVITIES).where(ACTIVITIES.ID.eq(id)).execute() == 1
    } catch (e: DataIntegrityViolationException) {
        if (constraintOf(e) != PARTICIPATION_KEY) throw e
        throw ConflictException(
            "이 활동을 담은 사용자가 있어 지울 수 없습니다",
            "Activity has participations: $id",
            "HAS_PARTICIPATIONS",
        )
    }

    // 활동 행들의 묶음·항목·단계·일정그룹·일정·선택지를 표마다 한 번씩 읽어 보낸 순서(position)대로 얹는다. 활동 행의 순서는 그대로 둔다.
    // 딸린 표는 활동 id만 바인드하고 그 아래(묶음 → 항목, 그룹 → 일정 → 선택지)는 하위 질의로 찾는다: 앞 표에서 읽은 id 목록을 다음 표의
    // in (…)에 넣으면 쪽 크기 100에 구분이 꽉 찬 활동이 모일 때 바인드 변수가 드라이버 한도(32767)를 넘는다
    private fun activities(records: List<ActivitiesRecord>): List<Activity> {
        if (records.isEmpty()) return emptyList()
        val activityIds = records.map { it.id!! }
        val groupRecords = dslContext.selectFrom(ACTIVITY_TRACK_GROUPS)
            .where(ACTIVITY_TRACK_GROUPS.ACTIVITY_ID.`in`(activityIds))
            .orderBy(ACTIVITY_TRACK_GROUPS.POSITION)
            .fetch()
        val trackRecords = dslContext.selectFrom(ACTIVITY_TRACKS)
            .where(ACTIVITY_TRACKS.GROUP_ID.`in`(groupsOf(activityIds)))
            .orderBy(ACTIVITY_TRACKS.POSITION)
            .fetch()
        val stages = activitySchedules.stages(activityIds)
        val scheduleGroups = activitySchedules.groups(activityIds)
        val tracks = trackRecords.groupBy({ it.groupId!! }, { it.toTrack() })
        val groups = groupRecords.groupBy({ it.activityId!! }, { it.toTrackGroup(tracks[it.id].orEmpty()) })
        val exceptions = JooqScheduleExceptionRepository(dslContext).exceptionsOf(activityIds)
        return records.map {
            it.toActivity(scheduleGroups[it.id].orEmpty(), groups[it.id].orEmpty(), stages[it.id].orEmpty())
                .withExceptions(exceptions.holidays[it.id].orEmpty(), exceptions.changes, exceptions.makeups)
        }
    }

    // 묶음·항목을 보낸 순서대로 넣거나 값만 고친다. 고칠 행은 원래 그 부모(묶음은 이 활동, 항목은 그 묶음)의 것만이다
    // (ActivityService가 찾았고 where가 다시 지킨다)
    private fun saveTrackGroups(activity: Activity) {
        activity.trackGroups.forEachIndexed { position, group ->
            val groupValues: Map<Field<*>, Any?> = mapOf(
                ACTIVITY_TRACK_GROUPS.POSITION to position,
                ACTIVITY_TRACK_GROUPS.LABEL to group.label.name,
                ACTIVITY_TRACK_GROUPS.NAME to group.name,
                ACTIVITY_TRACK_GROUPS.ICON to group.icon?.name,
                ACTIVITY_TRACK_GROUPS.MODE to group.mode.name,
                ACTIVITY_TRACK_GROUPS.HIDE_OTHER_TRACKS to group.hideOtherTracks,
            )
            val savedGroup = dslContext.insertInto(ACTIVITY_TRACK_GROUPS)
                .set(ACTIVITY_TRACK_GROUPS.ID, group.id)
                .set(ACTIVITY_TRACK_GROUPS.ACTIVITY_ID, activity.id)
                .set(groupValues)
                .onConflict(ACTIVITY_TRACK_GROUPS.ID)
                .doUpdate()
                .set(groupValues)
                .where(ACTIVITY_TRACK_GROUPS.ACTIVITY_ID.eq(activity.id))
                .execute()
            check(savedGroup == 1) { "Track group ${group.id} belongs to another activity" }
            group.tracks.forEachIndexed { trackPosition, track -> saveTrack(group, track, trackPosition) }
        }
    }

    private fun saveTrack(group: TrackGroup, track: Track, position: Int) {
        val values = values(track, position)
        val saved = dslContext.insertInto(ACTIVITY_TRACKS)
            .set(ACTIVITY_TRACKS.ID, track.id)
            .set(ACTIVITY_TRACKS.GROUP_ID, group.id)
            .set(values)
            .onConflict(ACTIVITY_TRACKS.ID)
            .doUpdate()
            .set(values)
            .where(ACTIVITY_TRACKS.GROUP_ID.eq(group.id))
            .execute()
        check(saved == 1) { "Track ${track.id} belongs to another group" }
    }

    // 이 활동들의 묶음·일정그룹·일정을 고르는 조건
    private fun groupsOf(activityIds: Collection<ActivityId>) = select(ACTIVITY_TRACK_GROUPS.ID)
        .from(ACTIVITY_TRACK_GROUPS)
        .where(ACTIVITY_TRACK_GROUPS.ACTIVITY_ID.`in`(activityIds))

    // 만들기·고치기가 함께 쓰는 값(id·시각 밖의 모든 칸). 날짜·시각은 두 칸에 나눠 넣고 장소가 없으면 여섯 칸을 모두 비운다
    private fun values(activity: Activity): Map<Field<*>, Any?> = mapOf(
        ACTIVITIES.PROGRAM_ID to activity.programId,
        ACTIVITIES.NAME to activity.name,
        ACTIVITIES.RECRUIT_FROM_DATE to activity.recruitment.from?.date,
        ACTIVITIES.RECRUIT_FROM_TIME to activity.recruitment.from?.time,
        ACTIVITIES.RECRUIT_TO_DATE to activity.recruitment.to?.date,
        ACTIVITIES.RECRUIT_TO_TIME to activity.recruitment.to?.time,
        ACTIVITIES.PERIOD_FROM_DATE to activity.period.from?.date,
        ACTIVITIES.PERIOD_FROM_TIME to activity.period.from?.time,
        ACTIVITIES.PERIOD_TO_DATE to activity.period.to?.date,
        ACTIVITIES.PERIOD_TO_TIME to activity.period.to?.time,
        ACTIVITIES.PLACE_NAME to activity.place?.name,
        ACTIVITIES.PLACE_ADDRESS to activity.place?.address,
        ACTIVITIES.PLACE_SHORT to activity.place?.short,
        ACTIVITIES.PLACE_LAT to activity.place?.lat,
        ACTIVITIES.PLACE_LNG to activity.place?.lng,
        ACTIVITIES.PLACE_REGION_CODE to activity.place?.regionCode,
        ACTIVITIES.PLACE_REGION_CITY to activity.place?.regionCity,
        ACTIVITIES.APPLY_URL to activity.applyUrl,
        ACTIVITIES.OFFICIAL_URL to activity.officialUrl,
        ACTIVITIES.DESCRIPTION to activity.description,
        ACTIVITIES.DESCRIPTION_SOURCE_URL to activity.descriptionSourceUrl,
        ACTIVITIES.ELIGIBILITY to activity.eligibility.toTypedArray(),
        ACTIVITIES.PREFERRED_ELIGIBILITY to activity.preferredEligibility.toTypedArray(),
        ACTIVITIES.FEE to activity.fee,
        ACTIVITIES.BENEFITS to activity.benefits.toTypedArray(),
        ACTIVITIES.JOIN_MODE to activity.joining.mode.name,
        ACTIVITIES.CAPACITY to activity.joining.capacity,
        ACTIVITIES.MIN_PARTICIPANTS to activity.joining.minParticipants,
        ACTIVITIES.CLOSED_AT to activity.closedAt,
        ACTIVITIES.ONLINE_LINKS_PUBLIC to activity.onlineLinksPublic,
    )

    // 항목의 값. 덮어쓰지 않는 칸은 null이다(장소는 여섯 칸, 활동 기간은 네 칸이 모두 null)
    private fun values(track: Track, position: Int): Map<Field<*>, Any?> = with(track.overrides) {
        mapOf(
            ACTIVITY_TRACKS.POSITION to position,
            ACTIVITY_TRACKS.NAME to track.name,
            ACTIVITY_TRACKS.PLACE_NAME to place?.name,
            ACTIVITY_TRACKS.PLACE_ADDRESS to place?.address,
            ACTIVITY_TRACKS.PLACE_SHORT to place?.short,
            ACTIVITY_TRACKS.PLACE_LAT to place?.lat,
            ACTIVITY_TRACKS.PLACE_LNG to place?.lng,
            ACTIVITY_TRACKS.PLACE_REGION_CODE to place?.regionCode,
            ACTIVITY_TRACKS.PLACE_REGION_CITY to place?.regionCity,
            ACTIVITY_TRACKS.ELIGIBILITY to eligibility?.toTypedArray(),
            ACTIVITY_TRACKS.PREFERRED_ELIGIBILITY to preferredEligibility?.toTypedArray(),
            ACTIVITY_TRACKS.FEE to fee,
            ACTIVITY_TRACKS.BENEFITS to benefits?.toTypedArray(),
            ACTIVITY_TRACKS.PERIOD_FROM_DATE to period?.from?.date,
            ACTIVITY_TRACKS.PERIOD_FROM_TIME to period?.from?.time,
            ACTIVITY_TRACKS.PERIOD_TO_DATE to period?.to?.date,
            ACTIVITY_TRACKS.PERIOD_TO_TIME to period?.to?.time,
            ACTIVITY_TRACKS.CAPACITY to track.capacity,
        )
    }

    private fun translated(activity: Activity, write: () -> Unit) = try {
        write()
    } catch (e: DataIntegrityViolationException) {
        throw when (constraintOf(e)) {
            PROGRAM_KEY -> InvalidInputException(
                "프로그램을 찾을 수 없습니다",
                "Program not found: ${activity.programId}",
                cause = e,
            )

            NAME_KEY -> ConflictException(
                "이 프로그램에 같은 이름의 활동이 이미 있습니다",
                "Activity name taken: ${activity.programId} ${activity.name}",
                "ACTIVITY_NAME_TAKEN",
            )

            // 사용자 단계 기록의 외래 키(#104, 지우기를 막는다). 서비스가 먼저 보므로 여기 오는 일은 드물다
            RECORDED_SCHEDULE_KEY -> ConflictException(
                "고른 사람이 있는 일정은 지울 수 없습니다",
                "Schedule in use: ${activity.id}",
                "SCHEDULE_IN_USE",
            )

            RECORDED_OPTION_KEY -> ConflictException(
                "고른 사람이 있는 상태 선택지는 지우거나 종류를 바꿀 수 없습니다",
                "Status option in use: ${activity.id}",
                "STATUS_OPTION_IN_USE",
            )

            else -> e
        }
    }

    private fun ActivitiesRecord.toActivity(
        scheduleGroups: List<ScheduleGroup>,
        trackGroups: List<TrackGroup>,
        stages: List<StageDefinition>,
    ) = Activity(
        id = id!!,
        programId = programId!!,
        name = name!!,
        recruitment = recruitment(),
        period = period(),
        place = place(),
        applyUrl = applyUrl,
        officialUrl = officialUrl,
        eligibility = eligibility!!.map { it!! },
        // V27 전의 행과 이전 서버가 만든 행은 null이다(빈 목록)
        preferredEligibility = preferredEligibility?.map { it!! }.orEmpty(),
        fee = fee,
        benefits = benefits!!.map { it!! },
        scheduleGroups = scheduleGroups,
        trackGroups = trackGroups,
        stages = stages,
        joining = Joining(JoinMode.valueOf(joinMode!!), capacity, minParticipants),
        // 응답이 서버 · DB 시간대에 따라 달라지지 않게 UTC로 맞춘다(만들 때 넣는 값과 같은 모양)
        closedAt = closedAt?.withOffsetSameInstant(ZoneOffset.UTC),
        description = description,
        descriptionSourceUrl = descriptionSourceUrl,
        onlineLinksPublic = onlineLinksPublic!!,
        // V91. 수집 반영만 쓴다(values에 없어 고치기가 지우지 않는다)
        collectionSource = collectedSourceUrl?.let { url ->
            collectedAt?.let { CollectionSource(url, it.withOffsetSameInstant(ZoneOffset.UTC)) }
        },
    )

    private fun ActivityTrackGroupsRecord.toTrackGroup(tracks: List<Track>) = TrackGroup(
        id = id!!,
        label = TrackGroupLabel.valueOf(label!!),
        name = name!!,
        icon = icon?.let(TrackGroupIcon::valueOf),
        tracks = tracks,
        mode = TrackMode.valueOf(mode!!),
        hideOtherTracks = hideOtherTracks!!,
    )

    private fun ActivitiesRecord.recruitment() = MomentRange(
        recruitFromDate?.let { Moment(it, recruitFromTime) },
        recruitToDate?.let { Moment(it, recruitToTime) },
    )

    private fun ActivitiesRecord.period() = MomentRange(
        periodFromDate?.let { Moment(it, periodFromTime) },
        periodToDate?.let { Moment(it, periodToTime) },
    )

    // 시 · 도 코드 · 시 · 군 · 구는 저장한 값이다(#106 · 지역 색인, 쓸 때의 장소 값. 글 칸에서 다시 읽지 않는다)
    private fun ActivitiesRecord.place() = Place.create(placeName, placeAddress, placeShort, placeLat, placeLng)
        ?.copy(regionCode = placeRegionCode, regionCity = placeRegionCity)

    // 항목이 덮어쓴 장소(덮어쓰지 않으면 다섯 칸이 모두 null이라 null). 시 · 도 코드 · 시 · 군 · 구는 위와 같다
    private fun ActivityTracksRecord.place() = Place.create(placeName, placeAddress, placeShort, placeLat, placeLng)
        ?.copy(regionCode = placeRegionCode, regionCity = placeRegionCity)

    private fun ActivityTracksRecord.toTrack() = Track(
        id = id!!,
        name = name!!,
        overrides = TrackOverrides(
            place = place(),
            eligibility = eligibility?.map { it!! },
            preferredEligibility = preferredEligibility?.map { it!! },
            fee = fee,
            benefits = benefits?.map { it!! },
            period = MomentRange(
                periodFromDate?.let { Moment(it, periodFromTime) },
                periodToDate?.let { Moment(it, periodToTime) },
            ).takeIf { it != MomentRange.UNKNOWN },
        ),
        capacity = capacity,
    )

    private companion object {
        // 발견 목록의 파생 표(representatives)가 내는 칸
        val REPRESENTATIVE_ID: Field<UUID> = field(name("representative_id"), SQLDataType.UUID)
        val BUCKET: Field<Int> = field(name("bucket"), SQLDataType.INTEGER)

        // 지난 시리즈의 묶음 번호(0 모집 중, 1 모집 예정)
        const val PAST_BUCKET = 2
        val SORT_AT: Field<LocalDateTime> = field(name("sort_at"), SQLDataType.LOCALDATETIME)

        // 지난 시리즈 묶음의 정렬 값: 기준일(RecruitmentConditions.referenceDate)을 2000-01-01을 축으로 뒤집은 날이다. 그래서 오름차순이
        // 기준일 내림차순(가장 최근 기수가 앞)이 되고, 세 묶음을 같은 (묶음, 정렬 값, id) 오름차순 하나로 줄 세우고 커서로 견준다.
        // 기준일을 모르면 9999-12-31(묶음의 끝). 시각이 아니므로 화면에 쓰지 않는다(커서 안에만 있다)
        val PAST_SORT_AT: Field<LocalDateTime> = field(
            "coalesce(cast(date '2000-01-01' + (date '2000-01-01' - {0}) as timestamp), timestamp '9999-12-31 00:00')",
            SQLDataType.LOCALDATETIME,
            RecruitmentConditions.referenceDate,
        )
        val RANK: Field<Int> = field(name("rank"), SQLDataType.INTEGER)

        // 반경 거르기의 거리(m, 공개 목록 · 발견 목록)
        val DISTANCE: Field<Double> = field(name("distance_m"), SQLDataType.DOUBLE)

        const val PROGRAM_KEY = "activities_program_id_fkey"
        const val NAME_KEY = "activities_program_name_key"
        const val PARTICIPATION_KEY = "activity_participations_activity_id_fkey"
        const val RECORDED_SCHEDULE_KEY = "activity_participation_stage_records_schedule_id_fkey"
        const val RECORDED_OPTION_KEY = "activity_participation_stage_records_status_option_id_fkey"
    }
}
