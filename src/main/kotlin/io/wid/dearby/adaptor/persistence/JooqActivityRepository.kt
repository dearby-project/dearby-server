package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ActivitiesRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.ActivitySchedulesRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.ActivityTrackGroupsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.ActivityTracksRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULE_STATUS_OPTIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACK_GROUPS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAM_TAGS
import io.wid.dearby.application.activity.ActivityBrowseFilter
import io.wid.dearby.application.activity.ActivitySummary
import io.wid.dearby.application.activity.DiscoverPosition
import io.wid.dearby.application.activity.DiscoverRow
import io.wid.dearby.application.activity.TrackGroupSummary
import io.wid.dearby.application.activity.TrackSummary
import io.wid.dearby.application.activity.required.ActivityRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.JoinMode
import io.wid.dearby.domain.activity.Joining
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.activity.Repeat
import io.wid.dearby.domain.activity.RepeatFrequency
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.SchedulePhase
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
import io.wid.dearby.domain.activity.TrackSchedule
import io.wid.dearby.domain.program.ProgramId
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Table
import org.jooq.TableField
import org.jooq.impl.DSL.case_
import org.jooq.impl.DSL.coalesce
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
// (activity_track_groups·activity_tracks, #96). 항목 일정은 기본 일정과 같은 표에 두고 activity_id 대신 track_id로 딸린다.
// 외래 키(프로그램)와 같은 프로그램 안 같은 이름(유일 색인) 위반은 제약 이름으로 가려 도메인 오류로 바꾼다.
// 고치기는 일정·선택지·묶음·항목 행을 지우고 다시 넣지 않는다: id가 같은 행은 그대로 두고 값만 고쳐(upsert) 그 행을 가리키는
// 다른 표의 행(뒤 이슈의 내 활동 단계 기록·고른 구분)이 남게 한다. 여러 테이블에 쓰는 일은 ActivityService의 트랜잭션 안에서 돈다.
// 딸린 행이 가리키는 곳은 이 활동 안(일정 → 활동이나 항목, 항목 → 묶음 → 활동, 대신하는 기본 일정)뿐이라 활동 행 잠금 하나로
// 차례가 정해진다. 조회는 여러 번에 나눠 읽으므로 부르는 쪽이 한 시점의 DB를 보게 한다(ActivityService)
@Repository
@Suppress("TooManyFunctions") // 함수 하나가 쿼리 하나다
class JooqActivityRepository(private val dslContext: DSLContext) : ActivityRepository {

    override fun findByIds(ids: Collection<ActivityId>): List<Activity> =
        activities(dslContext.selectFrom(ACTIVITIES).where(ACTIVITIES.ID.`in`(ids)).fetch())

    override fun findForUpdate(id: ActivityId): Activity? =
        activities(dslContext.selectFrom(ACTIVITIES).where(ACTIVITIES.ID.eq(id)).forUpdate().fetch()).singleOrNull()

    override fun findForNoKeyUpdate(id: ActivityId): Activity? = activities(
        dslContext.selectFrom(ACTIVITIES).where(ACTIVITIES.ID.eq(id)).forNoKeyUpdate().fetch(),
    ).singleOrNull()

    override fun findForKeyShare(id: ActivityId): Activity? =
        activities(dslContext.selectFrom(ACTIVITIES).where(ACTIVITIES.ID.eq(id)).forKeyShare().fetch()).singleOrNull()

    // 기본 일정은 activity_id로, 항목 일정은 항목 → 묶음으로 활동을 찾는다
    override fun findIdBySchedule(scheduleId: ScheduleId): ActivityId? = dslContext
        .select(coalesce(ACTIVITY_SCHEDULES.ACTIVITY_ID, ACTIVITY_TRACK_GROUPS.ACTIVITY_ID))
        .from(ACTIVITY_SCHEDULES)
        .leftJoin(ACTIVITY_TRACKS).on(ACTIVITY_TRACKS.ID.eq(ACTIVITY_SCHEDULES.TRACK_ID))
        .leftJoin(ACTIVITY_TRACK_GROUPS).on(ACTIVITY_TRACK_GROUPS.ID.eq(ACTIVITY_TRACKS.GROUP_ID))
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
        val records = dslContext.selectFrom(ACTIVITIES)
            .where(summaryCondition(status, programId, now, filter))
            .orderBy(
                case_().`when`(open, inline(0)).`when`(upcoming, inline(1)).otherwise(inline(2)),
                case_().`when`(open, ACTIVITIES.RECRUIT_TO_DATE).`when`(upcoming, ACTIVITIES.RECRUIT_FROM_DATE).asc(),
                case_().`when`(
                    RecruitmentConditions.closed(now),
                    RecruitmentConditions.referenceDate,
                ).desc().nullsLast(),
                ACTIVITIES.PROGRAM_ID,
                case_().`when`(open, RecruitmentConditions.endTime).`when`(upcoming, RecruitmentConditions.startTime),
                ACTIVITIES.ID,
            )
            .limit(limit)
            .offset(offset)
            .fetch()
        return summaries(records)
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
    ): List<DiscoverRow> {
        val representatives = representatives(tagId, now)
        val positions = dslContext.select(REPRESENTATIVE_ID, BUCKET, SORT_AT)
            .from(representatives)
            .where(discoverCondition(status))
            .and(
                after?.let { row(BUCKET, SORT_AT, REPRESENTATIVE_ID).gt(it.bucket, it.sortAt, it.activityId) }
                    ?: noCondition(),
            )
            .orderBy(BUCKET, SORT_AT, REPRESENTATIVE_ID)
            .limit(limit)
            .fetch { DiscoverPosition(it.value2()!!, it.value3()!!, it.value1()!!) }
        val records = dslContext.selectFrom(ACTIVITIES).where(
            ACTIVITIES.ID.`in`(
                positions.map {
                    it.activityId
                },
            ),
        ).fetch()
        val summaries = summaries(records).associateBy { it.id }
        return positions.mapNotNull { position -> summaries[position.activityId]?.let { DiscoverRow(it, position) } }
    }

    override fun countDiscoverRows(status: RecruitmentStatus?, tagId: UUID?, now: LocalDateTime): Int =
        dslContext.fetchCount(dslContext.selectOne().from(representatives(tagId, now)).where(discoverCondition(status)))

    // 공개 프로그램마다 대표 회차 하나: 모집 중이거나 모집 예정인 활동을 프로그램 안에서 (묶음, 마감이나 시작, id) 순으로 줄 세운 첫째.
    // 모집 중인 회차가 있는 프로그램은 묶음 0이므로 모집 예정 묶음에 다시 나오지 않는다
    private fun representatives(tagId: UUID?, now: LocalDateTime): Table<*> {
        val open = RecruitmentConditions.open(now)
        val bucket = case_().`when`(open, inline(0)).otherwise(inline(1))
        val sortAt = case_().`when`(open, RecruitmentConditions.end).otherwise(RecruitmentConditions.start)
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
        val ranked = dslContext.select(
            ACTIVITIES.ID.`as`(REPRESENTATIVE_ID),
            bucket.`as`(BUCKET),
            sortAt.`as`(SORT_AT),
            rowNumber().over(partitionBy(ACTIVITIES.PROGRAM_ID).orderBy(bucket, sortAt, ACTIVITIES.ID)).`as`(RANK),
        )
            .from(ACTIVITIES)
            .where(open.or(RecruitmentConditions.upcoming(now)))
            .and(listedProgram)
            .asTable("ranked")
        return dslContext.select(
            REPRESENTATIVE_ID,
            BUCKET,
            SORT_AT,
        ).from(ranked).where(RANK.eq(1)).asTable("representatives")
    }

    private fun discoverCondition(status: RecruitmentStatus?): Condition = when (status) {
        RecruitmentStatus.OPEN -> BUCKET.eq(0)
        RecruitmentStatus.UPCOMING -> BUCKET.eq(1)
        else -> noCondition()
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
        }.and(filter.query?.let(ACTIVITIES.NAME::containsIgnoreCase) ?: noCondition())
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
            saveSchedules(activity)
            saveTrackGroups(activity)
            TrackTargets.save(dslContext, activity)
        }
    }

    // 차례: 값 고치기 → 빠진 선택지 지우기 → 기본 일정 → 묶음·항목·항목 일정 → 빠진 항목 일정·항목·묶음 지우기 → 빠진 기본 일정 지우기.
    // 기본 일정을 맨 나중에 지우는 것은 항목 일정의 replaces_schedule_id가 먼저 새 대상으로 옮겨 가게 하려는 것이다
    // (그 외래 키는 커밋 때 검사하므로 차례가 틀려도 막히지는 않지만, 커밋 때 남은 위반은 500이 된다)
    override fun update(activity: Activity, at: OffsetDateTime) {
        translated(activity) {
            dslContext.update(ACTIVITIES)
                .set(values(activity))
                .set(ACTIVITIES.UPDATED_AT, at)
                .where(ACTIVITIES.ID.eq(activity.id))
                .execute()
            val tracks = activity.trackGroups.flatMap { it.tracks }
            val trackSchedules = tracks.flatMap { track -> track.overrides.schedules.map { it.schedule } }
            // 이 활동의 일정(기본·항목)에 달린 선택지 가운데 넘긴 활동에 없는 것. 지운 일정의 선택지는 외래 키가 함께 지운다
            dslContext.deleteFrom(ACTIVITY_SCHEDULE_STATUS_OPTIONS)
                .where(
                    ACTIVITY_SCHEDULE_STATUS_OPTIONS.SCHEDULE_ID.`in`(
                        select(ACTIVITY_SCHEDULES.ID).from(ACTIVITY_SCHEDULES).where(schedulesOf(listOf(activity.id))),
                    ),
                    ACTIVITY_SCHEDULE_STATUS_OPTIONS.ID.notIn(
                        (activity.schedules + trackSchedules).flatMap { schedule ->
                            schedule.statusOptions.map { it.id }
                        },
                    ),
                )
                .execute()
            saveSchedules(activity)
            saveTrackGroups(activity)
            TrackTargets.save(dslContext, activity)
            dslContext.deleteFrom(ACTIVITY_SCHEDULES)
                .where(
                    ACTIVITY_SCHEDULES.TRACK_ID.`in`(tracksOf(listOf(activity.id))),
                    ACTIVITY_SCHEDULES.ID.notIn(trackSchedules.map { it.id }),
                )
                .execute()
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
            dslContext.deleteFrom(ACTIVITY_SCHEDULES)
                .where(
                    ACTIVITY_SCHEDULES.ACTIVITY_ID.eq(activity.id),
                    ACTIVITY_SCHEDULES.ID.notIn(activity.schedules.map { it.id }),
                )
                .execute()
        }
    }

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

    // 활동 행들의 묶음·항목·일정·선택지를 표마다 한 번씩 읽어 보낸 순서(position)대로 얹는다. 활동 행의 순서는 그대로 둔다.
    // 딸린 표는 활동 id만 바인드하고 그 아래(묶음 → 항목 → 일정 → 선택지)는 하위 질의로 찾는다: 앞 표에서 읽은 id 목록을 다음 표의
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
        val scheduleRecords = dslContext.selectFrom(ACTIVITY_SCHEDULES)
            .where(schedulesOf(activityIds))
            .orderBy(ACTIVITY_SCHEDULES.POSITION)
            .fetch()
        val options: Map<ScheduleId, List<StatusOption>> = dslContext.selectFrom(ACTIVITY_SCHEDULE_STATUS_OPTIONS)
            .where(
                ACTIVITY_SCHEDULE_STATUS_OPTIONS.SCHEDULE_ID.`in`(
                    select(ACTIVITY_SCHEDULES.ID).from(ACTIVITY_SCHEDULES).where(schedulesOf(activityIds)),
                ),
            )
            .orderBy(ACTIVITY_SCHEDULE_STATUS_OPTIONS.POSITION)
            .fetchGroups({ it.scheduleId!! }, { StatusOption(it.id!!, StatusKind.valueOf(it.kind!!), it.label!!) })
        val (baseRecords, trackScheduleRecords) = scheduleRecords.partition { it.activityId != null }
        val schedules = baseRecords.groupBy({ it.activityId!! }, { it.toSchedule(options[it.id].orEmpty()) })
        val alsoTracks = TrackTargets.alsoTracks(dslContext, trackRecords.map { it.id!! })
        val skips = TrackTargets.skips(dslContext, trackRecords.map { it.id!! })
        // 짝지은 항목과 건너뛰는 일정은 묶음 · 일정의 순서로 맞춘다(저장한 순서가 없다)
        val trackOrder = trackRecords.mapIndexed { index, record -> record.id!! to index }.toMap()
        val scheduleOrder = scheduleRecords.mapIndexed { index, record -> record.id!! to index }.toMap()
        val trackSchedules: Map<TrackId, List<TrackSchedule>> = trackScheduleRecords.groupBy(
            { it.trackId!! },
            {
                TrackSchedule(
                    it.toSchedule(options[it.id].orEmpty()),
                    it.replacesScheduleId,
                    alsoTracks[it.id].orEmpty().sortedBy(trackOrder::get),
                )
            },
        )
        val tracks = trackRecords.groupBy(
            { it.groupId!! },
            { it.toTrack(trackSchedules[it.id].orEmpty(), skips[it.id].orEmpty().sortedBy(scheduleOrder::get)) },
        )
        val groups = groupRecords.groupBy({ it.activityId!! }, { it.toTrackGroup(tracks[it.id].orEmpty()) })
        return records.map { it.toActivity(schedules[it.id].orEmpty(), groups[it.id].orEmpty()) }
    }

    // 기본 일정과 선택지를 보낸 순서(position, 0부터)대로 넣거나, 같은 id의 행이 있으면 값만 고친다. 만들기는 모두 새 행이다.
    // 고칠 행은 이 활동의 것만이다(ActivityService가 본문의 id를 이 활동의 일정·선택지에서 찾았다). where가 그것을 다시 지킨다:
    // 다른 활동의 행이나 항목 일정과 id가 겹치면 고치지 않고(0행) 멈춘다
    private fun saveSchedules(activity: Activity) {
        activity.schedules.forEachIndexed { position, schedule ->
            saveSchedule(schedule, position, ACTIVITY_SCHEDULES.ACTIVITY_ID, activity.id, null)
        }
    }

    // 묶음·항목·항목 일정을 보낸 순서대로 넣거나 값만 고친다. 고칠 행은 원래 그 부모(묶음은 이 활동, 항목은 그 묶음,
    // 항목 일정은 그 항목)의 것만이다(ActivityService가 찾았고 where가 다시 지킨다)
    private fun saveTrackGroups(activity: Activity) {
        activity.trackGroups.forEachIndexed { position, group ->
            val groupValues: Map<Field<*>, Any?> = mapOf(
                ACTIVITY_TRACK_GROUPS.POSITION to position,
                ACTIVITY_TRACK_GROUPS.LABEL to group.label.name,
                ACTIVITY_TRACK_GROUPS.NAME to group.name,
                ACTIVITY_TRACK_GROUPS.ICON to group.icon?.name,
                ACTIVITY_TRACK_GROUPS.MODE to group.mode.name,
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
        track.overrides.schedules.forEachIndexed { schedulePosition, trackSchedule ->
            saveSchedule(
                trackSchedule.schedule,
                schedulePosition,
                ACTIVITY_SCHEDULES.TRACK_ID,
                track.id,
                trackSchedule.replaces,
            )
        }
    }

    // 일정 하나와 그 선택지. owner는 기본 일정이면 activity_id, 항목 일정이면 track_id다
    private fun saveSchedule(
        schedule: Schedule,
        position: Int,
        owner: TableField<ActivitySchedulesRecord, UUID?>,
        ownerId: UUID,
        replaces: ScheduleId?,
    ) {
        val values = values(schedule, position) + (ACTIVITY_SCHEDULES.REPLACES_SCHEDULE_ID to replaces)
        val saved = dslContext.insertInto(ACTIVITY_SCHEDULES)
            .set(ACTIVITY_SCHEDULES.ID, schedule.id)
            .set(owner, ownerId)
            .set(values)
            .onConflict(ACTIVITY_SCHEDULES.ID)
            .doUpdate()
            .set(values)
            .where(owner.eq(ownerId))
            .execute()
        check(saved == 1) { "Schedule ${schedule.id} belongs to another activity or track" }
        schedule.statusOptions.forEachIndexed { optionPosition, option ->
            val optionValues: Map<Field<*>, Any?> = mapOf(
                ACTIVITY_SCHEDULE_STATUS_OPTIONS.POSITION to optionPosition,
                ACTIVITY_SCHEDULE_STATUS_OPTIONS.KIND to option.kind.name,
                ACTIVITY_SCHEDULE_STATUS_OPTIONS.LABEL to option.label,
            )
            val savedOption = dslContext.insertInto(ACTIVITY_SCHEDULE_STATUS_OPTIONS)
                .set(ACTIVITY_SCHEDULE_STATUS_OPTIONS.ID, option.id)
                .set(ACTIVITY_SCHEDULE_STATUS_OPTIONS.SCHEDULE_ID, schedule.id)
                .set(optionValues)
                .onConflict(ACTIVITY_SCHEDULE_STATUS_OPTIONS.ID)
                .doUpdate()
                .set(optionValues)
                .where(ACTIVITY_SCHEDULE_STATUS_OPTIONS.SCHEDULE_ID.eq(schedule.id))
                .execute()
            check(savedOption == 1) { "Status option ${option.id} belongs to another schedule" }
        }
    }

    // 이 활동들의 묶음·항목·일정(기본과 항목)을 고르는 조건
    private fun groupsOf(activityIds: Collection<ActivityId>) = select(ACTIVITY_TRACK_GROUPS.ID)
        .from(ACTIVITY_TRACK_GROUPS)
        .where(ACTIVITY_TRACK_GROUPS.ACTIVITY_ID.`in`(activityIds))

    private fun tracksOf(activityIds: Collection<ActivityId>) =
        select(ACTIVITY_TRACKS.ID).from(ACTIVITY_TRACKS).where(ACTIVITY_TRACKS.GROUP_ID.`in`(groupsOf(activityIds)))

    private fun schedulesOf(activityIds: Collection<ActivityId>): Condition =
        ACTIVITY_SCHEDULES.ACTIVITY_ID.`in`(activityIds).or(ACTIVITY_SCHEDULES.TRACK_ID.`in`(tracksOf(activityIds)))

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
        ACTIVITIES.APPLY_URL to activity.applyUrl,
        ACTIVITIES.OFFICIAL_URL to activity.officialUrl,
        ACTIVITIES.ELIGIBILITY to activity.eligibility.toTypedArray(),
        ACTIVITIES.PREFERRED_ELIGIBILITY to activity.preferredEligibility.toTypedArray(),
        ACTIVITIES.FEE to activity.fee,
        ACTIVITIES.BENEFITS to activity.benefits.toTypedArray(),
        ACTIVITIES.JOIN_MODE to activity.joining.mode.name,
        ACTIVITIES.CAPACITY to activity.joining.capacity,
        ACTIVITIES.MIN_PARTICIPANTS to activity.joining.minParticipants,
        ACTIVITIES.CLOSED_AT to activity.closedAt,
    )

    private fun values(schedule: Schedule, position: Int): Map<Field<*>, Any?> = mapOf(
        ACTIVITY_SCHEDULES.POSITION to position,
        ACTIVITY_SCHEDULES.PHASE to schedule.phase.name,
        ACTIVITY_SCHEDULES.TITLE to schedule.title,
        ACTIVITY_SCHEDULES.FROM_DATE to schedule.from?.date,
        ACTIVITY_SCHEDULES.FROM_TIME to schedule.from?.time,
        ACTIVITY_SCHEDULES.TO_DATE to schedule.to?.date,
        ACTIVITY_SCHEDULES.TO_TIME to schedule.to?.time,
        ACTIVITY_SCHEDULES.DATE_LABEL to schedule.dateLabel,
        ACTIVITY_SCHEDULES.PLACE_NAME to schedule.place?.name,
        ACTIVITY_SCHEDULES.PLACE_ADDRESS to schedule.place?.address,
        ACTIVITY_SCHEDULES.PLACE_SHORT to schedule.place?.short,
        ACTIVITY_SCHEDULES.PLACE_LAT to schedule.place?.lat,
        ACTIVITY_SCHEDULES.PLACE_LNG to schedule.place?.lng,
        ACTIVITY_SCHEDULES.ONLINE_URL to schedule.onlineUrl,
        ACTIVITY_SCHEDULES.REPEAT_FREQUENCY to schedule.repeat?.frequency?.name,
        ACTIVITY_SCHEDULES.REPEAT_INTERVAL to schedule.repeat?.interval,
        ACTIVITY_SCHEDULES.REPEAT_WEEKDAYS to schedule.repeat?.weekdays.orEmpty().map { it.name }.toTypedArray(),
        ACTIVITY_SCHEDULES.REPEAT_MONTH_DAY to schedule.repeat?.monthDay,
        ACTIVITY_SCHEDULES.REPEAT_NTH to schedule.repeat?.nth,
        ACTIVITY_SCHEDULES.REPEAT_NTH_WEEKDAY to schedule.repeat?.nthWeekday?.name,
        ACTIVITY_SCHEDULES.REPEAT_MONTH to schedule.repeat?.month,
        ACTIVITY_SCHEDULES.REPEAT_UNTIL to schedule.repeat?.until,
        ACTIVITY_SCHEDULES.REPEAT_COUNT to schedule.repeat?.count,
        ACTIVITY_SCHEDULES.SKIP_DATES to schedule.repeat?.skipDates.orEmpty().toTypedArray(),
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
            ACTIVITY_TRACKS.ELIGIBILITY to eligibility?.toTypedArray(),
            ACTIVITY_TRACKS.PREFERRED_ELIGIBILITY to preferredEligibility?.toTypedArray(),
            ACTIVITY_TRACKS.FEE to fee,
            ACTIVITY_TRACKS.BENEFITS to benefits?.toTypedArray(),
            ACTIVITY_TRACKS.PERIOD_FROM_DATE to period?.from?.date,
            ACTIVITY_TRACKS.PERIOD_FROM_TIME to period?.from?.time,
            ACTIVITY_TRACKS.PERIOD_TO_DATE to period?.to?.date,
            ACTIVITY_TRACKS.PERIOD_TO_TIME to period?.to?.time,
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

    private fun ActivitiesRecord.toActivity(schedules: List<Schedule>, trackGroups: List<TrackGroup>) = Activity(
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
        schedules = schedules,
        trackGroups = trackGroups,
        joining = Joining(JoinMode.valueOf(joinMode!!), capacity, minParticipants),
        // 응답이 서버 · DB 시간대에 따라 달라지지 않게 UTC로 맞춘다(만들 때 넣는 값과 같은 모양)
        closedAt = closedAt?.withOffsetSameInstant(ZoneOffset.UTC),
    )

    private fun ActivitySchedulesRecord.toSchedule(statusOptions: List<StatusOption>) = Schedule(
        id = id!!,
        phase = SchedulePhase.valueOf(phase!!),
        title = title!!,
        from = fromDate?.let { Moment(it, fromTime) },
        to = toDate?.let { Moment(it, toTime) },
        dateLabel = dateLabel,
        statusOptions = statusOptions,
        place = Place.create(placeName, placeAddress, placeShort, placeLat, placeLng),
        onlineUrl = onlineUrl,
        repeat = repeatFrequency?.let {
            Repeat(
                frequency = RepeatFrequency.valueOf(it),
                interval = repeatInterval!!,
                weekdays = repeatWeekdays!!.map { day -> DayOfWeek.valueOf(day!!) },
                monthDay = repeatMonthDay,
                nth = repeatNth,
                nthWeekday = repeatNthWeekday?.let(DayOfWeek::valueOf),
                month = repeatMonth,
                until = repeatUntil,
                count = repeatCount,
                skipDates = skipDates!!.filterNotNull(),
            )
        },
    )

    private fun ActivityTrackGroupsRecord.toTrackGroup(tracks: List<Track>) = TrackGroup(
        id = id!!,
        label = TrackGroupLabel.valueOf(label!!),
        name = name!!,
        icon = icon?.let(TrackGroupIcon::valueOf),
        tracks = tracks,
        mode = TrackMode.valueOf(mode!!),
    )

    private fun ActivitiesRecord.recruitment() = MomentRange(
        recruitFromDate?.let { Moment(it, recruitFromTime) },
        recruitToDate?.let { Moment(it, recruitToTime) },
    )

    private fun ActivitiesRecord.period() = MomentRange(
        periodFromDate?.let { Moment(it, periodFromTime) },
        periodToDate?.let { Moment(it, periodToTime) },
    )

    // 시 · 도 코드는 저장한 값이다(#106, 쓸 때의 장소 값. 글 칸에서 다시 읽지 않는다)
    private fun ActivitiesRecord.place() =
        Place.create(placeName, placeAddress, placeShort, placeLat, placeLng)?.copy(regionCode = placeRegionCode)

    // 항목이 덮어쓴 장소(덮어쓰지 않으면 다섯 칸이 모두 null이라 null). 시 · 도 코드는 위와 같다
    private fun ActivityTracksRecord.place() =
        Place.create(placeName, placeAddress, placeShort, placeLat, placeLng)?.copy(regionCode = placeRegionCode)

    private fun ActivityTracksRecord.toTrack(schedules: List<TrackSchedule>, skips: List<ScheduleId>) = Track(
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
            schedules = schedules,
            skips = skips,
        ),
    )

    private companion object {
        // 발견 목록의 파생 표(representatives)가 내는 칸
        val REPRESENTATIVE_ID: Field<UUID> = field(name("representative_id"), SQLDataType.UUID)
        val BUCKET: Field<Int> = field(name("bucket"), SQLDataType.INTEGER)
        val SORT_AT: Field<LocalDateTime> = field(name("sort_at"), SQLDataType.LOCALDATETIME)
        val RANK: Field<Int> = field(name("rank"), SQLDataType.INTEGER)

        const val PROGRAM_KEY = "activities_program_id_fkey"
        const val NAME_KEY = "activities_program_name_key"
        const val PARTICIPATION_KEY = "activity_participations_activity_id_fkey"
        const val RECORDED_SCHEDULE_KEY = "activity_participation_stage_records_schedule_id_fkey"
        const val RECORDED_OPTION_KEY = "activity_participation_stage_records_status_option_id_fkey"
    }
}
