package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ActivitiesRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.ActivitySchedulesRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULE_STATUS_OPTIONS
import io.wid.dearby.application.activity.required.ActivityRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.StatusKind
import io.wid.dearby.domain.activity.StatusOption
import io.wid.dearby.domain.program.ProgramId
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL.select
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 활동과 그 일정·상태 선택지(activities·activity_schedules·activity_schedule_status_options). 외래 키(프로그램)와 같은 프로그램 안
// 같은 이름(유일 색인) 위반은 제약 이름으로 가려 도메인 오류로 바꾼다.
// 고치기는 일정·선택지 행을 지우고 다시 넣지 않는다: id가 같은 행은 그대로 두고 값만 고쳐(upsert) 그 행을 가리키는 다른 표의 행
// (뒤 이슈의 내 활동 단계 기록·시간표)이 남게 한다. 여러 테이블에 쓰는 일은 ActivityService의 트랜잭션 안에서 돈다.
// 딸린 행이 가리키는 곳은 이 활동 안(일정 → 활동, 선택지 → 일정)뿐이라 활동 행 잠금 하나로 차례가 정해진다.
// 조회는 활동, 일정, 선택지를 세 번에 읽으므로 부르는 쪽이 한 시점의 DB를 보게 한다(ActivityService)
@Repository
class JooqActivityRepository(private val dslContext: DSLContext) : ActivityRepository {

    override fun findById(id: ActivityId): Activity? =
        activities(dslContext.selectFrom(ACTIVITIES).where(ACTIVITIES.ID.eq(id)).fetch()).singleOrNull()

    override fun findForUpdate(id: ActivityId): Activity? =
        activities(dslContext.selectFrom(ACTIVITIES).where(ACTIVITIES.ID.eq(id)).forUpdate().fetch()).singleOrNull()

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

    override fun create(activity: Activity, at: OffsetDateTime) {
        translated(activity) {
            dslContext.insertInto(ACTIVITIES)
                .set(ACTIVITIES.ID, activity.id)
                .set(values(activity))
                .set(ACTIVITIES.CREATED_AT, at)
                .set(ACTIVITIES.UPDATED_AT, at)
                .execute()
            saveSchedules(activity)
        }
    }

    override fun update(activity: Activity, at: OffsetDateTime) {
        translated(activity) {
            dslContext.update(ACTIVITIES)
                .set(values(activity))
                .set(ACTIVITIES.UPDATED_AT, at)
                .where(ACTIVITIES.ID.eq(activity.id))
                .execute()
            // 넘긴 활동에 없는 일정과 선택지를 지운다(지운 일정의 선택지는 외래 키가 함께 지운다). 남는 행은 아래에서 값만 고친다
            dslContext.deleteFrom(ACTIVITY_SCHEDULES)
                .where(
                    ACTIVITY_SCHEDULES.ACTIVITY_ID.eq(activity.id),
                    ACTIVITY_SCHEDULES.ID.notIn(activity.schedules.map { it.id }),
                )
                .execute()
            dslContext.deleteFrom(ACTIVITY_SCHEDULE_STATUS_OPTIONS)
                .where(
                    ACTIVITY_SCHEDULE_STATUS_OPTIONS.SCHEDULE_ID.`in`(
                        select(ACTIVITY_SCHEDULES.ID)
                            .from(ACTIVITY_SCHEDULES)
                            .where(ACTIVITY_SCHEDULES.ACTIVITY_ID.eq(activity.id)),
                    ),
                    ACTIVITY_SCHEDULE_STATUS_OPTIONS.ID.notIn(
                        activity.schedules.flatMap { schedule -> schedule.statusOptions.map { it.id } },
                    ),
                )
                .execute()
            saveSchedules(activity)
        }
    }

    override fun delete(id: ActivityId): Boolean =
        dslContext.deleteFrom(ACTIVITIES).where(ACTIVITIES.ID.eq(id)).execute() == 1

    // 활동 행들의 일정과 선택지를 한 번씩 읽어 보낸 순서(position)대로 얹는다. 활동 행의 순서는 그대로 둔다
    private fun activities(records: List<ActivitiesRecord>): List<Activity> {
        if (records.isEmpty()) return emptyList()
        val scheduleRecords = dslContext.selectFrom(ACTIVITY_SCHEDULES)
            .where(ACTIVITY_SCHEDULES.ACTIVITY_ID.`in`(records.map { it.id }))
            .orderBy(ACTIVITY_SCHEDULES.POSITION)
            .fetch()
        val options: Map<ScheduleId, List<StatusOption>> = dslContext.selectFrom(ACTIVITY_SCHEDULE_STATUS_OPTIONS)
            .where(ACTIVITY_SCHEDULE_STATUS_OPTIONS.SCHEDULE_ID.`in`(scheduleRecords.map { it.id }))
            .orderBy(ACTIVITY_SCHEDULE_STATUS_OPTIONS.POSITION)
            .fetchGroups({ it.scheduleId!! }, { StatusOption(it.id!!, StatusKind.valueOf(it.kind!!), it.label!!) })
        val schedules = scheduleRecords.groupBy({ it.activityId!! }, { it.toSchedule(options[it.id].orEmpty()) })
        return records.map { it.toActivity(schedules[it.id].orEmpty()) }
    }

    // 일정과 선택지를 보낸 순서(position, 0부터)대로 넣거나, 같은 id의 행이 있으면 값만 고친다. 만들기는 모두 새 행이다.
    // 고칠 행은 이 활동의 것만이다(ActivityService가 본문의 id를 이 활동의 일정·선택지에서 찾았다). where가 그것을 다시 지킨다:
    // 다른 활동의 행과 id가 겹치면 고치지 않고(0행) 멈춘다
    private fun saveSchedules(activity: Activity) {
        activity.schedules.forEachIndexed { position, schedule ->
            val values = values(schedule, position)
            val saved = dslContext.insertInto(ACTIVITY_SCHEDULES)
                .set(ACTIVITY_SCHEDULES.ID, schedule.id)
                .set(ACTIVITY_SCHEDULES.ACTIVITY_ID, activity.id)
                .set(values)
                .onConflict(ACTIVITY_SCHEDULES.ID)
                .doUpdate()
                .set(values)
                .where(ACTIVITY_SCHEDULES.ACTIVITY_ID.eq(activity.id))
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
    }

    // 만들기·고치기가 함께 쓰는 값(id·시각 밖의 모든 칸). 날짜·시각은 두 칸에 나눠 넣고 장소가 없으면 다섯 칸을 모두 비운다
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
        ACTIVITIES.APPLY_URL to activity.applyUrl,
        ACTIVITIES.OFFICIAL_URL to activity.officialUrl,
        ACTIVITIES.ELIGIBILITY to activity.eligibility.toTypedArray(),
        ACTIVITIES.FEE to activity.fee,
        ACTIVITIES.BENEFITS to activity.benefits.toTypedArray(),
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
    )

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

            else -> e
        }
    }

    private fun ActivitiesRecord.toActivity(schedules: List<Schedule>) = Activity(
        id = id!!,
        programId = programId!!,
        name = name!!,
        recruitment = MomentRange(
            recruitFromDate?.let { Moment(it, recruitFromTime) },
            recruitToDate?.let { Moment(it, recruitToTime) },
        ),
        period = MomentRange(
            periodFromDate?.let { Moment(it, periodFromTime) },
            periodToDate?.let { Moment(it, periodToTime) },
        ),
        place = Place.create(placeName, placeAddress, placeShort, placeLat, placeLng),
        applyUrl = applyUrl,
        officialUrl = officialUrl,
        eligibility = eligibility!!.map { it!! },
        fee = fee,
        benefits = benefits!!.map { it!! },
        schedules = schedules,
    )

    private fun ActivitySchedulesRecord.toSchedule(statusOptions: List<StatusOption>) = Schedule(
        id = id!!,
        phase = SchedulePhase.valueOf(phase!!),
        title = title!!,
        from = fromDate?.let { Moment(it, fromTime) },
        to = toDate?.let { Moment(it, toTime) },
        dateLabel = dateLabel,
        statusOptions = statusOptions,
    )

    private companion object {
        const val PROGRAM_KEY = "activities_program_id_fkey"
        const val NAME_KEY = "activities_program_name_key"
    }
}
