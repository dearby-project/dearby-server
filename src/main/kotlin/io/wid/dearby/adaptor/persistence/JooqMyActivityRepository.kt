package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.MY_ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.MY_ACTIVITY_STAGE_RECORDS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.MY_ACTIVITY_TRACKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.myactivity.required.MyActivityRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.myactivity.MyActivity
import io.wid.dearby.domain.myactivity.SaveType
import io.wid.dearby.domain.myactivity.StageRecord
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.jooq.impl.DSL.noCondition
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 내 활동 기록(my_activities)과 고른 구분(my_activity_tracks), 단계 기록(my_activity_stage_records), #104.
// 모든 조회·쓰기는 사용자 id로 거른다(남의 기록을 읽거나 바꾸는 길이 없다). 딸린 두 표는 담은 기록 행을 지우면 함께 지워진다.
// 주인만 보는 기록이라 탈퇴한 주인을 조회에서 따로 거르지 않는다(프로젝트와 같다). 여러 표에 쓰는 일은 MyActivityService의 트랜잭션 안에서 돈다
@Repository
class JooqMyActivityRepository(private val dslContext: DSLContext) : MyActivityRepository {

    override fun findAll(userId: UserId): List<MyActivity> = myActivities(userId, null, forUpdate = false)

    override fun find(userId: UserId, activityId: ActivityId): MyActivity? =
        myActivities(userId, activityId, forUpdate = false).singleOrNull()

    override fun findForUpdate(userId: UserId, activityId: ActivityId): MyActivity? =
        myActivities(userId, activityId, forUpdate = true).singleOrNull()

    // 담은 기록 행은 있으면 값만 바꾸고(처음 담은 시각은 그대로) 고른 구분은 지우고 다시 넣는다. 같은 사용자의 동시 저장은
    // 이 upsert의 행 잠금에서 차례가 정해진다. 사용자 FK 위반은 계정이 지워진 것이다(토큰은 1분 동안 남는다)
    override fun save(myActivity: MyActivity, at: OffsetDateTime) {
        try {
            dslContext.insertInto(MY_ACTIVITIES)
                .set(MY_ACTIVITIES.USER_ID, myActivity.userId)
                .set(MY_ACTIVITIES.ACTIVITY_ID, myActivity.activityId)
                .set(MY_ACTIVITIES.SAVE_TYPE, myActivity.saveType.name)
                .set(MY_ACTIVITIES.CREATED_AT, myActivity.savedAt)
                .set(MY_ACTIVITIES.UPDATED_AT, at)
                .onConflict(MY_ACTIVITIES.USER_ID, MY_ACTIVITIES.ACTIVITY_ID)
                .doUpdate()
                .set(MY_ACTIVITIES.SAVE_TYPE, myActivity.saveType.name)
                .set(MY_ACTIVITIES.UPDATED_AT, at)
                .execute()
        } catch (e: DataIntegrityViolationException) {
            if (constraintOf(e) != USER_FOREIGN_KEY) throw e
            throw AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: ${myActivity.userId}", e)
        }
        dslContext.deleteFrom(MY_ACTIVITY_TRACKS)
            .where(
                MY_ACTIVITY_TRACKS.USER_ID.eq(myActivity.userId),
                MY_ACTIVITY_TRACKS.ACTIVITY_ID.eq(myActivity.activityId),
            )
            .execute()
        myActivity.trackIds.forEach {
            dslContext.insertInto(MY_ACTIVITY_TRACKS)
                .set(MY_ACTIVITY_TRACKS.USER_ID, myActivity.userId)
                .set(MY_ACTIVITY_TRACKS.ACTIVITY_ID, myActivity.activityId)
                .set(MY_ACTIVITY_TRACKS.TRACK_ID, it)
                .execute()
        }
    }

    override fun delete(userId: UserId, activityId: ActivityId): Boolean =
        dslContext.deleteFrom(MY_ACTIVITIES).where(own(userId, activityId)).execute() == 1

    override fun saveRecord(userId: UserId, activityId: ActivityId, stageRecord: StageRecord) {
        dslContext.insertInto(MY_ACTIVITY_STAGE_RECORDS)
            .set(MY_ACTIVITY_STAGE_RECORDS.USER_ID, userId)
            .set(MY_ACTIVITY_STAGE_RECORDS.ACTIVITY_ID, activityId)
            .set(MY_ACTIVITY_STAGE_RECORDS.SCHEDULE_ID, stageRecord.scheduleId)
            .set(MY_ACTIVITY_STAGE_RECORDS.STATUS_OPTION_ID, stageRecord.statusOptionId)
            .set(MY_ACTIVITY_STAGE_RECORDS.RECORDED_AT, stageRecord.recordedAt)
            .onConflict(MY_ACTIVITY_STAGE_RECORDS.USER_ID, MY_ACTIVITY_STAGE_RECORDS.SCHEDULE_ID)
            .doUpdate()
            .set(MY_ACTIVITY_STAGE_RECORDS.STATUS_OPTION_ID, stageRecord.statusOptionId)
            .set(MY_ACTIVITY_STAGE_RECORDS.RECORDED_AT, stageRecord.recordedAt)
            .execute()
    }

    override fun deleteRecord(userId: UserId, scheduleId: ScheduleId) {
        dslContext.deleteFrom(MY_ACTIVITY_STAGE_RECORDS)
            .where(MY_ACTIVITY_STAGE_RECORDS.USER_ID.eq(userId), MY_ACTIVITY_STAGE_RECORDS.SCHEDULE_ID.eq(scheduleId))
            .execute()
    }

    // 탈퇴한 계정(users를 읽기만 한다)의 담은 기록. 딸린 두 표는 외래 키가 함께 지운다
    override fun deleteOfUsersWithdrawnBefore(before: OffsetDateTime): Int = dslContext.deleteFrom(MY_ACTIVITIES)
        .where(MY_ACTIVITIES.USER_ID.`in`(DSL.select(USERS.ID).from(USERS).where(USERS.DELETED_AT.lt(before))))
        .execute()

    private fun own(userId: UserId, activityId: ActivityId) =
        MY_ACTIVITIES.USER_ID.eq(userId).and(MY_ACTIVITIES.ACTIVITY_ID.eq(activityId))

    // 그 사용자의 담은 기록(activityId가 있으면 그 활동의 것만)과 고른 구분·단계 기록을 표마다 한 번씩 읽어 얹는다.
    // 세 표 모두 사용자 id로 거른다. forUpdate면 담은 기록 행을 잠근다
    private fun myActivities(userId: UserId, activityId: ActivityId?, forUpdate: Boolean): List<MyActivity> {
        val select = dslContext.selectFrom(MY_ACTIVITIES)
            .where(MY_ACTIVITIES.USER_ID.eq(userId), activityId?.let(MY_ACTIVITIES.ACTIVITY_ID::eq) ?: noCondition())
        val records = if (forUpdate) select.forUpdate().fetch() else select.fetch()
        if (records.isEmpty()) return emptyList()
        val trackIds = dslContext.selectFrom(MY_ACTIVITY_TRACKS)
            .where(
                MY_ACTIVITY_TRACKS.USER_ID.eq(userId),
                activityId?.let(MY_ACTIVITY_TRACKS.ACTIVITY_ID::eq) ?: noCondition(),
            )
            .fetchGroups({ it.activityId!! }, { it.trackId!! })
        val stageRecords = dslContext.selectFrom(MY_ACTIVITY_STAGE_RECORDS)
            .where(
                MY_ACTIVITY_STAGE_RECORDS.USER_ID.eq(userId),
                activityId?.let(MY_ACTIVITY_STAGE_RECORDS.ACTIVITY_ID::eq) ?: noCondition(),
            )
            .fetchGroups(
                { it.activityId!! },
                { StageRecord(it.scheduleId!!, it.statusOptionId!!, it.recordedAt!!) },
            )
        return records.map {
            MyActivity(
                userId = it.userId!!,
                activityId = it.activityId!!,
                saveType = SaveType.valueOf(it.saveType!!),
                trackIds = trackIds[it.activityId].orEmpty(),
                records = stageRecords[it.activityId].orEmpty(),
                savedAt = it.createdAt!!,
            )
        }
    }

    private companion object {
        const val USER_FOREIGN_KEY = "my_activities_user_id_fkey"
    }
}
