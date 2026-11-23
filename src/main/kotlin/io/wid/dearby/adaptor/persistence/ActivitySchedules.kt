package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ActivitySchedulesRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULE_GROUPS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULE_GROUP_TRACKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULE_STATUS_OPTIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SELECTION_STAGES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACK_GROUPS
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.Place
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
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.activity.TrackTarget
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL.select
import java.time.DayOfWeek

// 활동의 일정 쪽 표(V57): 선발 단계(activity_selection_stages), 일정그룹과 붙인 항목(activity_schedule_groups ·
// activity_schedule_group_tracks), 일정과 상태 선택지(activity_schedules · activity_schedule_status_options).
// JooqActivityRepository가 활동 행 · 구분과 함께 읽고 쓴다(그 저장소가 너무 커지지 않게 나눠 둔 것이고 따로 쓰지 않는다).
// 딸린 표는 활동 id만 바인드하고 그 아래(그룹 → 일정 → 선택지)는 하위 질의로 찾는다
internal class ActivitySchedules(private val dslContext: DSLContext) {

    // 활동마다 선발 단계(순서대로)
    fun stages(activityIds: Collection<ActivityId>): Map<ActivityId, List<StageDefinition>> =
        dslContext.selectFrom(ACTIVITY_SELECTION_STAGES)
            .where(ACTIVITY_SELECTION_STAGES.ACTIVITY_ID.`in`(activityIds))
            .orderBy(ACTIVITY_SELECTION_STAGES.POSITION)
            .fetchGroups({ it.activityId!! }, { StageDefinition(it.id!!, it.name!!) })

    // 활동마다 일정그룹(순서대로)과 그 일정 · 선택지
    fun groups(activityIds: Collection<ActivityId>): Map<ActivityId, List<ScheduleGroup>> {
        val options: Map<ScheduleId, List<StatusOption>> = dslContext.selectFrom(ACTIVITY_SCHEDULE_STATUS_OPTIONS)
            .where(
                ACTIVITY_SCHEDULE_STATUS_OPTIONS.SCHEDULE_ID.`in`(
                    select(ACTIVITY_SCHEDULES.ID).from(ACTIVITY_SCHEDULES).where(schedulesOf(activityIds)),
                ),
            )
            .orderBy(ACTIVITY_SCHEDULE_STATUS_OPTIONS.POSITION)
            .fetchGroups({ it.scheduleId!! }, { StatusOption(it.id!!, StatusKind.valueOf(it.kind!!), it.label!!) })
        val schedules: Map<ScheduleGroupId, List<Schedule>> = dslContext.selectFrom(ACTIVITY_SCHEDULES)
            .where(schedulesOf(activityIds))
            .orderBy(ACTIVITY_SCHEDULES.POSITION)
            .fetchGroups({ it.groupId!! }, { it.toSchedule(options[it.id].orEmpty()) })
        // 그룹에 붙인 항목은 묶음 순서, 묶음 안에서는 항목 순서로 읽는다
        val targets: Map<ScheduleGroupId, List<TrackId>> = dslContext
            .select(ACTIVITY_SCHEDULE_GROUP_TRACKS.GROUP_ID, ACTIVITY_SCHEDULE_GROUP_TRACKS.TRACK_ID)
            .from(ACTIVITY_SCHEDULE_GROUP_TRACKS)
            .join(ACTIVITY_TRACKS).on(ACTIVITY_TRACKS.ID.eq(ACTIVITY_SCHEDULE_GROUP_TRACKS.TRACK_ID))
            .join(ACTIVITY_TRACK_GROUPS).on(ACTIVITY_TRACK_GROUPS.ID.eq(ACTIVITY_TRACKS.GROUP_ID))
            .where(ACTIVITY_SCHEDULE_GROUP_TRACKS.GROUP_ID.`in`(groupsOf(activityIds)))
            .orderBy(ACTIVITY_TRACK_GROUPS.POSITION, ACTIVITY_TRACKS.POSITION)
            .fetchGroups({ it.value1()!! }, { it.value2()!! })
        return dslContext.selectFrom(ACTIVITY_SCHEDULE_GROUPS)
            .where(ACTIVITY_SCHEDULE_GROUPS.ACTIVITY_ID.`in`(activityIds))
            .orderBy(ACTIVITY_SCHEDULE_GROUPS.POSITION)
            .fetchGroups(
                { it.activityId!! },
                { ScheduleGroup(it.id!!, TrackTarget(targets[it.id].orEmpty()), schedules[it.id].orEmpty()) },
            )
    }

    // 단계 → 일정그룹 · 붙인 항목 · 일정 · 선택지 차례로 넣거나 고친다. 항목(activity_tracks)은 먼저 저장돼 있어야 한다
    fun save(activity: Activity) {
        saveStages(activity)
        saveScheduleGroups(activity)
    }

    // 고치기에서 넘긴 활동에 없는 선택지를 지운다(일정을 고치기 전에: 지운 일정의 선택지는 외래 키가 함께 지운다)
    fun deleteMissingOptions(activity: Activity) {
        dslContext.deleteFrom(ACTIVITY_SCHEDULE_STATUS_OPTIONS)
            .where(
                ACTIVITY_SCHEDULE_STATUS_OPTIONS.SCHEDULE_ID.`in`(
                    select(ACTIVITY_SCHEDULES.ID).from(ACTIVITY_SCHEDULES).where(schedulesOf(listOf(activity.id))),
                ),
                ACTIVITY_SCHEDULE_STATUS_OPTIONS.ID.notIn(
                    activity.allSchedules().flatMap { schedule -> schedule.statusOptions.map { it.id } },
                ),
            )
            .execute()
    }

    // 고치기에서 넘긴 활동에 없는 일정 · 일정그룹 · 단계를 지운다(save 뒤에: 일정이 새 그룹 · 단계로 옮겨 간 다음)
    fun deleteMissing(activity: Activity) {
        dslContext.deleteFrom(ACTIVITY_SCHEDULES)
            .where(schedulesOf(listOf(activity.id)), ACTIVITY_SCHEDULES.ID.notIn(activity.allSchedules().map { it.id }))
            .execute()
        dslContext.deleteFrom(ACTIVITY_SCHEDULE_GROUPS)
            .where(
                ACTIVITY_SCHEDULE_GROUPS.ACTIVITY_ID.eq(activity.id),
                ACTIVITY_SCHEDULE_GROUPS.ID.notIn(activity.scheduleGroups.map { it.id }),
            )
            .execute()
        dslContext.deleteFrom(ACTIVITY_SELECTION_STAGES)
            .where(
                ACTIVITY_SELECTION_STAGES.ACTIVITY_ID.eq(activity.id),
                ACTIVITY_SELECTION_STAGES.ID.notIn(activity.stages.map { it.id }),
            )
            .execute()
    }

    // 선발 단계를 보낸 순서대로 넣거나 값만 고친다(이 활동의 것만)
    private fun saveStages(activity: Activity) {
        activity.stages.forEachIndexed { position, stage ->
            val saved = dslContext.insertInto(ACTIVITY_SELECTION_STAGES)
                .set(ACTIVITY_SELECTION_STAGES.ID, stage.id)
                .set(ACTIVITY_SELECTION_STAGES.ACTIVITY_ID, activity.id)
                .set(ACTIVITY_SELECTION_STAGES.POSITION, position)
                .set(ACTIVITY_SELECTION_STAGES.NAME, stage.name)
                .onConflict(ACTIVITY_SELECTION_STAGES.ID)
                .doUpdate()
                .set(ACTIVITY_SELECTION_STAGES.POSITION, position)
                .set(ACTIVITY_SELECTION_STAGES.NAME, stage.name)
                .where(ACTIVITY_SELECTION_STAGES.ACTIVITY_ID.eq(activity.id))
                .execute()
            check(saved == 1) { "Selection stage ${stage.id} belongs to another activity" }
        }
    }

    // 일정그룹과 붙인 항목, 그 일정과 선택지를 보낸 순서(position, 0부터)대로 넣거나, 같은 id의 행이 있으면 값만 고친다.
    // 그룹을 모두 넣은 뒤에 일정을 넣는다: 일정은 이 활동의 다른 그룹으로 옮겨 갈 수 있다. 붙인 항목은 지우고 다시 넣는다(가리키는 행이 없다)
    private fun saveScheduleGroups(activity: Activity) {
        activity.scheduleGroups.forEachIndexed { position, group ->
            val saved = dslContext.insertInto(ACTIVITY_SCHEDULE_GROUPS)
                .set(ACTIVITY_SCHEDULE_GROUPS.ID, group.id)
                .set(ACTIVITY_SCHEDULE_GROUPS.ACTIVITY_ID, activity.id)
                .set(ACTIVITY_SCHEDULE_GROUPS.POSITION, position)
                .onConflict(ACTIVITY_SCHEDULE_GROUPS.ID)
                .doUpdate()
                .set(ACTIVITY_SCHEDULE_GROUPS.POSITION, position)
                .where(ACTIVITY_SCHEDULE_GROUPS.ACTIVITY_ID.eq(activity.id))
                .execute()
            check(saved == 1) { "Schedule group ${group.id} belongs to another activity" }
        }
        dslContext.deleteFrom(ACTIVITY_SCHEDULE_GROUP_TRACKS)
            .where(ACTIVITY_SCHEDULE_GROUP_TRACKS.GROUP_ID.`in`(groupsOf(listOf(activity.id))))
            .execute()
        activity.scheduleGroups.forEach { group ->
            group.target.trackIds.forEach { track ->
                dslContext.insertInto(ACTIVITY_SCHEDULE_GROUP_TRACKS)
                    .set(ACTIVITY_SCHEDULE_GROUP_TRACKS.GROUP_ID, group.id)
                    .set(ACTIVITY_SCHEDULE_GROUP_TRACKS.TRACK_ID, track)
                    .execute()
            }
            group.schedules.forEachIndexed { position, schedule -> saveSchedule(activity, group, schedule, position) }
        }
    }

    // 일정 하나와 그 선택지. 고칠 행은 이 활동의 일정만이다(ActivityService가 본문의 id를 이 활동의 일정에서 찾았고 where가 다시 지킨다:
    // 다른 활동의 행과 id가 겹치면 고치지 않고(0행) 멈춘다)
    private fun saveSchedule(activity: Activity, group: ScheduleGroup, schedule: Schedule, position: Int) {
        val values = values(schedule, position) + (ACTIVITY_SCHEDULES.GROUP_ID to group.id)
        val saved = dslContext.insertInto(ACTIVITY_SCHEDULES)
            .set(ACTIVITY_SCHEDULES.ID, schedule.id)
            .set(values)
            .onConflict(ACTIVITY_SCHEDULES.ID)
            .doUpdate()
            .set(values)
            .where(ACTIVITY_SCHEDULES.GROUP_ID.`in`(groupsOf(listOf(activity.id))))
            .execute()
        check(saved == 1) { "Schedule ${schedule.id} belongs to another activity" }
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

    // 이 활동들의 일정그룹 · 일정을 고르는 조건
    private fun groupsOf(activityIds: Collection<ActivityId>) = select(ACTIVITY_SCHEDULE_GROUPS.ID)
        .from(ACTIVITY_SCHEDULE_GROUPS)
        .where(ACTIVITY_SCHEDULE_GROUPS.ACTIVITY_ID.`in`(activityIds))

    private fun schedulesOf(activityIds: Collection<ActivityId>): Condition =
        ACTIVITY_SCHEDULES.GROUP_ID.`in`(groupsOf(activityIds))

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
        ACTIVITY_SCHEDULES.PLACE_REGION_CODE to schedule.place?.regionCode,
        ACTIVITY_SCHEDULES.PLACE_REGION_CITY to schedule.place?.regionCity,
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
        ACTIVITY_SCHEDULES.STAGE_ID to schedule.stage?.stageId,
        ACTIVITY_SCHEDULES.STAGE_ROLE to schedule.stage?.role?.name,
    )

    private fun ActivitySchedulesRecord.toSchedule(statusOptions: List<StatusOption>) = Schedule(
        id = id!!,
        phase = SchedulePhase.valueOf(phase!!),
        title = title!!,
        from = fromDate?.let { Moment(it, fromTime) },
        to = toDate?.let { Moment(it, toTime) },
        dateLabel = dateLabel,
        statusOptions = statusOptions,
        // 시 · 도 · 시 · 군 · 구는 저장한 값(V88, 정규화가 찾은 값일 수 있다)이 있으면 그것, 없으면 글 칸에서 읽는다
        place = Place.create(placeName, placeAddress, placeShort, placeLat, placeLng)?.let { place ->
            placeRegionCode?.let { place.copy(regionCode = it, regionCity = placeRegionCity) } ?: place
        },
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
        stage = stageId?.let { StageRef(it, StageRole.valueOf(stageRole!!)) },
        sourceUrl = sourceUrl, // V91. 수집 반영만 쓴다(values에 없어 고치기가 지우지 않는다)
    )
}
