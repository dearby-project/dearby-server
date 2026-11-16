package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ActivityScheduleExceptionsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_HOLIDAYS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULE_EXCEPTIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULE_GROUPS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULE_MAKEUPS
import io.wid.dearby.application.schedulechange.required.ScheduleExceptionRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.Holiday
import io.wid.dearby.domain.activity.OccurrenceChange
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.ScheduleId
import org.jooq.DSLContext
import org.jooq.impl.DSL.select
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.OffsetDateTime

// 쉬는 날 · 회차 예외 · 보강 표시. 활동을 읽을 때 붙이는 일(exceptionsOf)도 여기 두고 활동 저장소가 부른다
@Repository
class JooqScheduleExceptionRepository(private val dslContext: DSLContext) : ScheduleExceptionRepository {

    override fun findHolidays(activityId: ActivityId): List<Holiday> =
        holidaysOf(listOf(activityId))[activityId].orEmpty()

    override fun replaceHolidays(activityId: ActivityId, holidays: List<Holiday>, at: OffsetDateTime) {
        dslContext.deleteFrom(ACTIVITY_HOLIDAYS).where(ACTIVITY_HOLIDAYS.ACTIVITY_ID.eq(activityId)).execute()
        holidays.forEachIndexed { position, holiday ->
            dslContext.insertInto(ACTIVITY_HOLIDAYS)
                .set(ACTIVITY_HOLIDAYS.ID, holiday.id)
                .set(ACTIVITY_HOLIDAYS.ACTIVITY_ID, activityId)
                .set(ACTIVITY_HOLIDAYS.POSITION, position)
                .set(ACTIVITY_HOLIDAYS.FROM_DATE, holiday.from)
                .set(ACTIVITY_HOLIDAYS.TO_DATE, holiday.to)
                .set(ACTIVITY_HOLIDAYS.NAME, holiday.name)
                .set(ACTIVITY_HOLIDAYS.CREATED_AT, at)
                .execute()
        }
    }

    override fun saveChange(scheduleId: ScheduleId, change: OccurrenceChange, by: UserId, at: OffsetDateTime) {
        val record = dslContext.newRecord(ACTIVITY_SCHEDULE_EXCEPTIONS).apply {
            this.scheduleId = scheduleId
            occurrenceDate = change.date
            cancelled = change.cancelled
            title = change.title
            fromTime = change.fromTime
            toTime = change.toTime
            placeName = change.place?.name
            placeAddress = change.place?.address
            placeShort = change.place?.short
            placeLat = change.place?.lat
            placeLng = change.place?.lng
            onlineUrl = change.onlineUrl
            updatedBy = by
            updatedAt = at
        }
        dslContext.insertInto(ACTIVITY_SCHEDULE_EXCEPTIONS).set(record)
            .onConflict(ACTIVITY_SCHEDULE_EXCEPTIONS.SCHEDULE_ID, ACTIVITY_SCHEDULE_EXCEPTIONS.OCCURRENCE_DATE)
            .doUpdate().set(record)
            .execute()
    }

    override fun deleteChange(scheduleId: ScheduleId, date: LocalDate): Boolean =
        dslContext.deleteFrom(ACTIVITY_SCHEDULE_EXCEPTIONS)
            .where(
                ACTIVITY_SCHEDULE_EXCEPTIONS.SCHEDULE_ID.eq(scheduleId),
                ACTIVITY_SCHEDULE_EXCEPTIONS.OCCURRENCE_DATE.eq(date),
            )
            .execute() == 1

    override fun moveChanges(from: ScheduleId, to: ScheduleId, since: LocalDate) {
        dslContext.update(ACTIVITY_SCHEDULE_EXCEPTIONS)
            .set(ACTIVITY_SCHEDULE_EXCEPTIONS.SCHEDULE_ID, to)
            .where(
                ACTIVITY_SCHEDULE_EXCEPTIONS.SCHEDULE_ID.eq(from),
                ACTIVITY_SCHEDULE_EXCEPTIONS.OCCURRENCE_DATE.ge(since),
            )
            .execute()
    }

    override fun setMakeup(scheduleId: ScheduleId, makeup: Boolean, at: OffsetDateTime) {
        if (makeup) {
            dslContext.insertInto(ACTIVITY_SCHEDULE_MAKEUPS)
                .set(ACTIVITY_SCHEDULE_MAKEUPS.SCHEDULE_ID, scheduleId)
                .set(ACTIVITY_SCHEDULE_MAKEUPS.CREATED_AT, at)
                .onConflictDoNothing()
                .execute()
        } else {
            dslContext.deleteFrom(ACTIVITY_SCHEDULE_MAKEUPS).where(ACTIVITY_SCHEDULE_MAKEUPS.SCHEDULE_ID.eq(scheduleId))
                .execute()
        }
    }

    // 활동마다 쉬는 날, 일정마다 회차 예외, 보강 표시한 일정
    fun exceptionsOf(activityIds: Collection<ActivityId>): Loaded {
        val schedules = select(ACTIVITY_SCHEDULES.ID).from(ACTIVITY_SCHEDULES)
            .join(ACTIVITY_SCHEDULE_GROUPS).on(ACTIVITY_SCHEDULE_GROUPS.ID.eq(ACTIVITY_SCHEDULES.GROUP_ID))
            .where(ACTIVITY_SCHEDULE_GROUPS.ACTIVITY_ID.`in`(activityIds))
        val changes = dslContext.selectFrom(ACTIVITY_SCHEDULE_EXCEPTIONS)
            .where(ACTIVITY_SCHEDULE_EXCEPTIONS.SCHEDULE_ID.`in`(schedules))
            .fetch()
            .groupBy({ it.scheduleId!! }, { it.toChange() })
            .mapValues { (_, list) -> list.associateBy { it.date } }
        val makeups = dslContext.select(ACTIVITY_SCHEDULE_MAKEUPS.SCHEDULE_ID).from(ACTIVITY_SCHEDULE_MAKEUPS)
            .where(ACTIVITY_SCHEDULE_MAKEUPS.SCHEDULE_ID.`in`(schedules))
            .fetch { it.value1()!! }
            .toSet()
        return Loaded(holidaysOf(activityIds), changes, makeups)
    }

    private fun holidaysOf(activityIds: Collection<ActivityId>): Map<ActivityId, List<Holiday>> =
        dslContext.selectFrom(ACTIVITY_HOLIDAYS)
            .where(ACTIVITY_HOLIDAYS.ACTIVITY_ID.`in`(activityIds))
            .orderBy(ACTIVITY_HOLIDAYS.POSITION)
            .fetchGroups({ it.activityId!! }, { Holiday(it.id!!, it.fromDate!!, it.toDate!!, it.name) })

    private fun ActivityScheduleExceptionsRecord.toChange() = OccurrenceChange(
        date = occurrenceDate!!,
        cancelled = cancelled!!,
        title = title,
        fromTime = fromTime,
        toTime = toTime,
        place = Place.create(placeName, placeAddress, placeShort, placeLat, placeLng),
        onlineUrl = onlineUrl,
    )

    data class Loaded(
        val holidays: Map<ActivityId, List<Holiday>>,
        val changes: Map<ScheduleId, Map<LocalDate, OccurrenceChange>>,
        val makeups: Set<ScheduleId>,
    )
}
