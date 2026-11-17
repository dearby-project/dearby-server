package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ActivityParticipationsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.ActivityStageResultsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_PARTICIPATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_PARTICIPATION_STAGE_RECORDS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_PARTICIPATION_TRACKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SELECTION_SETTINGS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_STAGE_RESULTS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.TEAM_MEMBERS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.activity.required.RecordedOptions
import io.wid.dearby.application.participation.Applicant
import io.wid.dearby.application.participation.required.ParticipationRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.StageId
import io.wid.dearby.domain.activity.StatusOptionId
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.participation.Application
import io.wid.dearby.domain.participation.ApprovalStatus
import io.wid.dearby.domain.participation.Completion
import io.wid.dearby.domain.participation.CompletionSource
import io.wid.dearby.domain.participation.Participation
import io.wid.dearby.domain.participation.ResultNotice
import io.wid.dearby.domain.participation.SaveType
import io.wid.dearby.domain.participation.StageOutcome
import io.wid.dearby.domain.participation.StageRecord
import io.wid.dearby.domain.participation.StageResult
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.jooq.impl.DSL.noCondition
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 참가 기록(activity_participations)과 고른 구분(activity_participation_tracks), 단계 기록(activity_participation_stage_records), #104.
// 모든 조회·쓰기는 사용자 id로 거른다(남의 기록을 읽거나 바꾸는 길이 없다). 딸린 두 표는 참가 기록 행을 지우면 함께 지워진다.
// 주인만 보는 기록이라 탈퇴한 주인을 조회에서 따로 거르지 않는다(프로젝트와 같다). 여러 표에 쓰는 일은 ParticipationService의 트랜잭션 안에서 돈다
@Repository
@Suppress("TooManyFunctions") // 함수 하나가 쿼리 하나다
class JooqParticipationRepository(private val dslContext: DSLContext) :
    ParticipationRepository,
    RecordedOptions {

    override fun findAll(userId: UserId): List<Participation> = participations(userId, null, forUpdate = false)

    override fun find(userId: UserId, activityId: ActivityId): Participation? =
        participations(userId, activityId, forUpdate = false).singleOrNull()

    override fun findForUpdate(userId: UserId, activityId: ActivityId): Participation? =
        participations(userId, activityId, forUpdate = true).singleOrNull()

    // 참가 기록 행은 있으면 값만 바꾸고(처음 담은 시각은 그대로) 고른 구분은 지우고 다시 넣는다. 같은 사용자의 동시 저장은
    // 이 upsert의 행 잠금에서 차례가 정해진다. 사용자 FK 위반은 계정이 지워진 것이다(토큰은 1분 동안 남는다)
    override fun save(participation: Participation, at: OffsetDateTime) {
        try {
            dslContext.insertInto(ACTIVITY_PARTICIPATIONS)
                .set(ACTIVITY_PARTICIPATIONS.USER_ID, participation.userId)
                .set(ACTIVITY_PARTICIPATIONS.ACTIVITY_ID, participation.activityId)
                .set(ACTIVITY_PARTICIPATIONS.SAVE_TYPE, participation.saveType.name)
                .set(ACTIVITY_PARTICIPATIONS.CREATED_AT, participation.savedAt)
                .set(ACTIVITY_PARTICIPATIONS.UPDATED_AT, at)
                .set(applicationValues(participation))
                .onConflict(ACTIVITY_PARTICIPATIONS.USER_ID, ACTIVITY_PARTICIPATIONS.ACTIVITY_ID)
                .doUpdate()
                .set(ACTIVITY_PARTICIPATIONS.SAVE_TYPE, participation.saveType.name)
                .set(ACTIVITY_PARTICIPATIONS.UPDATED_AT, at)
                // 신청 칸(#117)은 읽은 기록의 값을 그대로 다시 쓴다(담기 PUT은 신청을 바꾸지 않는다: Participation.save가 그대로 둔다)
                .set(applicationValues(participation))
                .execute()
        } catch (e: DataIntegrityViolationException) {
            if (constraintOf(e) != USER_FOREIGN_KEY) throw e
            throw AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: ${participation.userId}", e)
        }
        dslContext.deleteFrom(ACTIVITY_PARTICIPATION_TRACKS)
            .where(
                ACTIVITY_PARTICIPATION_TRACKS.USER_ID.eq(participation.userId),
                ACTIVITY_PARTICIPATION_TRACKS.ACTIVITY_ID.eq(participation.activityId),
            )
            .execute()
        participation.trackIds.forEach {
            dslContext.insertInto(ACTIVITY_PARTICIPATION_TRACKS)
                .set(ACTIVITY_PARTICIPATION_TRACKS.USER_ID, participation.userId)
                .set(ACTIVITY_PARTICIPATION_TRACKS.ACTIVITY_ID, participation.activityId)
                .set(ACTIVITY_PARTICIPATION_TRACKS.TRACK_ID, it)
                .execute()
        }
        // 선발 단계의 결과(V60)도 읽은 기록의 값으로 통째로 다시 쓴다(거절된 뒤 다시 신청하면 비워진다)
        dslContext.deleteFrom(ACTIVITY_STAGE_RESULTS)
            .where(
                ACTIVITY_STAGE_RESULTS.USER_ID.eq(participation.userId),
                ACTIVITY_STAGE_RESULTS.ACTIVITY_ID.eq(participation.activityId),
            )
            .execute()
        participation.application?.results.orEmpty().forEach {
            dslContext.insertInto(ACTIVITY_STAGE_RESULTS)
                .set(ACTIVITY_STAGE_RESULTS.USER_ID, participation.userId)
                .set(ACTIVITY_STAGE_RESULTS.ACTIVITY_ID, participation.activityId)
                .set(ACTIVITY_STAGE_RESULTS.STAGE_KEY, it.stageKey)
                .set(ACTIVITY_STAGE_RESULTS.OUTCOME, it.outcome.name)
                .set(ACTIVITY_STAGE_RESULTS.MARKED_BY, it.markedBy)
                .set(ACTIVITY_STAGE_RESULTS.MARKED_AT, it.markedAt)
                .set(ACTIVITY_STAGE_RESULTS.ANNOUNCED_AT, it.announcedAt)
                .execute()
        }
    }

    override fun findApplications(activityId: ActivityId, forUpdate: Boolean): List<Participation> {
        val select = dslContext.select(ACTIVITY_PARTICIPATIONS.asterisk())
            .from(ACTIVITY_PARTICIPATIONS)
            .join(USERS).on(USERS.ID.eq(ACTIVITY_PARTICIPATIONS.USER_ID))
            .where(ACTIVITY_PARTICIPATIONS.ACTIVITY_ID.eq(activityId))
            .and(ACTIVITY_PARTICIPATIONS.APPROVAL_STATUS.isNotNull)
            .and(USERS.DELETED_AT.isNull)
            .orderBy(ACTIVITY_PARTICIPATIONS.APPLIED_AT, ACTIVITY_PARTICIPATIONS.USER_ID)
        val rows = (if (forUpdate) select.forUpdate().of(ACTIVITY_PARTICIPATIONS).fetch() else select.fetch())
            .into(ACTIVITY_PARTICIPATIONS)
        if (rows.isEmpty()) return emptyList()
        val trackIds = dslContext.selectFrom(ACTIVITY_PARTICIPATION_TRACKS)
            .where(ACTIVITY_PARTICIPATION_TRACKS.ACTIVITY_ID.eq(activityId))
            .fetchGroups({ it.userId!! }, { it.trackId!! })
        val results = dslContext.selectFrom(ACTIVITY_STAGE_RESULTS)
            .where(ACTIVITY_STAGE_RESULTS.ACTIVITY_ID.eq(activityId))
            .fetchGroups({ it.userId!! }, { it.toResult() })
        return rows.map { it.toParticipation(trackIds[it.userId].orEmpty(), emptyList(), results[it.userId].orEmpty()) }
    }

    override fun findResultNotice(activityId: ActivityId): ResultNotice = dslContext
        .select(ACTIVITY_SELECTION_SETTINGS.RESULT_NOTICE)
        .from(ACTIVITY_SELECTION_SETTINGS)
        .where(ACTIVITY_SELECTION_SETTINGS.ACTIVITY_ID.eq(activityId))
        .fetchOne()?.value1()?.let(ResultNotice::valueOf) ?: ResultNotice.IMMEDIATE

    override fun saveResultNotice(activityId: ActivityId, resultNotice: ResultNotice) {
        dslContext.insertInto(ACTIVITY_SELECTION_SETTINGS)
            .set(ACTIVITY_SELECTION_SETTINGS.ACTIVITY_ID, activityId)
            .set(ACTIVITY_SELECTION_SETTINGS.RESULT_NOTICE, resultNotice.name)
            .onConflict(ACTIVITY_SELECTION_SETTINGS.ACTIVITY_ID)
            .doUpdate()
            .set(ACTIVITY_SELECTION_SETTINGS.RESULT_NOTICE, resultNotice.name)
            .execute()
    }

    override fun delete(userId: UserId, activityId: ActivityId): Boolean =
        dslContext.deleteFrom(ACTIVITY_PARTICIPATIONS).where(own(userId, activityId)).execute() == 1

    override fun deleteBookmark(userId: UserId, activityId: ActivityId): Boolean = dslContext
        .deleteFrom(ACTIVITY_PARTICIPATIONS)
        .where(own(userId, activityId))
        .and(ACTIVITY_PARTICIPATIONS.SAVE_TYPE.eq(SaveType.BOOKMARKED.name))
        .execute() == 1

    // 찜한 때는 그 행의 updated_at이다(V80, 찜 기록은 담은 방식을 바꾸거나 다시 담을 때만 쓰인다)
    override fun findBookmarks(userId: UserId): Map<ActivityId, OffsetDateTime> = dslContext
        .select(ACTIVITY_PARTICIPATIONS.ACTIVITY_ID, ACTIVITY_PARTICIPATIONS.UPDATED_AT)
        .from(ACTIVITY_PARTICIPATIONS)
        .where(ACTIVITY_PARTICIPATIONS.USER_ID.eq(userId))
        .and(ACTIVITY_PARTICIPATIONS.SAVE_TYPE.eq(SaveType.BOOKMARKED.name))
        .fetch()
        .associate { it.value1()!! to it.value2()!! }

    override fun saveRecord(userId: UserId, activityId: ActivityId, stageRecord: StageRecord) {
        dslContext.insertInto(ACTIVITY_PARTICIPATION_STAGE_RECORDS)
            .set(ACTIVITY_PARTICIPATION_STAGE_RECORDS.USER_ID, userId)
            .set(ACTIVITY_PARTICIPATION_STAGE_RECORDS.ACTIVITY_ID, activityId)
            .set(ACTIVITY_PARTICIPATION_STAGE_RECORDS.SCHEDULE_ID, stageRecord.scheduleId)
            .set(ACTIVITY_PARTICIPATION_STAGE_RECORDS.STATUS_OPTION_ID, stageRecord.statusOptionId)
            .set(ACTIVITY_PARTICIPATION_STAGE_RECORDS.RECORDED_AT, stageRecord.recordedAt)
            .onConflict(ACTIVITY_PARTICIPATION_STAGE_RECORDS.USER_ID, ACTIVITY_PARTICIPATION_STAGE_RECORDS.SCHEDULE_ID)
            .doUpdate()
            .set(ACTIVITY_PARTICIPATION_STAGE_RECORDS.STATUS_OPTION_ID, stageRecord.statusOptionId)
            .set(ACTIVITY_PARTICIPATION_STAGE_RECORDS.RECORDED_AT, stageRecord.recordedAt)
            .execute()
    }

    override fun deleteRecord(userId: UserId, scheduleId: ScheduleId) {
        dslContext.deleteFrom(ACTIVITY_PARTICIPATION_STAGE_RECORDS)
            .where(
                ACTIVITY_PARTICIPATION_STAGE_RECORDS.USER_ID.eq(userId),
                ACTIVITY_PARTICIPATION_STAGE_RECORDS.SCHEDULE_ID.eq(scheduleId),
            )
            .execute()
    }

    // 탈퇴한 계정(users를 읽기만 한다)의 참가 기록. 딸린 두 표는 외래 키가 함께 지운다
    override fun deleteOfUsersWithdrawnBefore(before: OffsetDateTime): Int =
        dslContext.deleteFrom(ACTIVITY_PARTICIPATIONS)
            .where(
                ACTIVITY_PARTICIPATIONS.USER_ID.`in`(
                    DSL.select(USERS.ID).from(USERS).where(USERS.DELETED_AT.lt(before)),
                ),
            )
            .execute()

    // 활동 고치기가 읽는다(RecordedOptions). 일정 id 색인으로 찾는다
    override fun find(scheduleIds: Collection<ScheduleId>): Map<ScheduleId, Set<StatusOptionId>> = dslContext
        .selectDistinct(
            ACTIVITY_PARTICIPATION_STAGE_RECORDS.SCHEDULE_ID,
            ACTIVITY_PARTICIPATION_STAGE_RECORDS.STATUS_OPTION_ID,
        )
        .from(ACTIVITY_PARTICIPATION_STAGE_RECORDS)
        .where(ACTIVITY_PARTICIPATION_STAGE_RECORDS.SCHEDULE_ID.`in`(scheduleIds))
        .fetchGroups({ it.value1()!! }, { it.value2()!! })
        .mapValues { it.value.toSet() }

    private fun own(userId: UserId, activityId: ActivityId) =
        ACTIVITY_PARTICIPATIONS.USER_ID.eq(userId).and(ACTIVITY_PARTICIPATIONS.ACTIVITY_ID.eq(activityId))

    // 그 사용자의 참가 기록(activityId가 있으면 그 활동의 것만)과 고른 구분·단계 기록을 표마다 한 번씩 읽어 얹는다.
    // 세 표 모두 사용자 id로 거른다. forUpdate면 참가 기록 행을 잠근다
    private fun participations(userId: UserId, activityId: ActivityId?, forUpdate: Boolean): List<Participation> {
        val select = dslContext.selectFrom(ACTIVITY_PARTICIPATIONS)
            .where(
                ACTIVITY_PARTICIPATIONS.USER_ID.eq(userId),
                activityId?.let(ACTIVITY_PARTICIPATIONS.ACTIVITY_ID::eq) ?: noCondition(),
            )
        val records = if (forUpdate) select.forUpdate().fetch() else select.fetch()
        if (records.isEmpty()) return emptyList()
        val trackIds = dslContext.selectFrom(ACTIVITY_PARTICIPATION_TRACKS)
            .where(
                ACTIVITY_PARTICIPATION_TRACKS.USER_ID.eq(userId),
                activityId?.let(ACTIVITY_PARTICIPATION_TRACKS.ACTIVITY_ID::eq) ?: noCondition(),
            )
            .fetchGroups({ it.activityId!! }, { it.trackId!! })
        val stageRecords = dslContext.selectFrom(ACTIVITY_PARTICIPATION_STAGE_RECORDS)
            .where(
                ACTIVITY_PARTICIPATION_STAGE_RECORDS.USER_ID.eq(userId),
                activityId?.let(ACTIVITY_PARTICIPATION_STAGE_RECORDS.ACTIVITY_ID::eq) ?: noCondition(),
            )
            .fetchGroups(
                { it.activityId!! },
                { StageRecord(it.scheduleId!!, it.statusOptionId!!, it.recordedAt!!) },
            )
        val results = dslContext.selectFrom(ACTIVITY_STAGE_RESULTS)
            .where(
                ACTIVITY_STAGE_RESULTS.USER_ID.eq(userId),
                activityId?.let(ACTIVITY_STAGE_RESULTS.ACTIVITY_ID::eq) ?: noCondition(),
            )
            .fetchGroups({ it.activityId!! }, { it.toResult() })
        return records.map {
            it.toParticipation(
                trackIds[it.activityId].orEmpty(),
                stageRecords[it.activityId].orEmpty(),
                results[it.activityId].orEmpty(),
            )
        }
    }

    private fun ActivityParticipationsRecord.toParticipation(
        trackIds: List<TrackId>,
        stageRecords: List<StageRecord>,
        results: List<StageResult>,
    ) = Participation(
        userId = userId!!,
        activityId = activityId!!,
        saveType = SaveType.valueOf(saveType!!),
        trackIds = trackIds,
        records = stageRecords,
        savedAt = createdAt!!,
        application = approvalStatus?.let { status ->
            Application(
                ApprovalStatus.valueOf(status),
                appliedAt!!.withOffsetSameInstant(ZoneOffset.UTC),
                decidedBy,
                decidedAt?.withOffsetSameInstant(ZoneOffset.UTC),
                results,
                confirmationRequest = confirmationRequest!!,
                requestedCompletion = requestedCompletion!!,
            )
        },
        completion = completedAt?.let {
            Completion(
                it.withOffsetSameInstant(ZoneOffset.UTC),
                CompletionSource.valueOf(completionSource!!),
                completedBy,
            )
        },
        teamId = teamId,
        attendedAt = attendedAt?.withOffsetSameInstant(ZoneOffset.UTC),
    )

    private fun ActivityStageResultsRecord.toResult() = StageResult(
        stageKey!!,
        StageOutcome.valueOf(outcome!!),
        markedBy,
        markedAt!!.withOffsetSameInstant(ZoneOffset.UTC),
        announcedAt?.withOffsetSameInstant(ZoneOffset.UTC),
    )

    // 승인된 신청 수(정원 셈, #117). 탈퇴한 사람과 except(결정 · 신청하는 그 사람)는 세지 않는다
    override fun countApproved(activityId: ActivityId, except: UserId): Int = dslContext.fetchCount(
        dslContext.selectOne().from(
            ACTIVITY_PARTICIPATIONS,
        ).join(USERS).on(USERS.ID.eq(ACTIVITY_PARTICIPATIONS.USER_ID))
            .where(ACTIVITY_PARTICIPATIONS.ACTIVITY_ID.eq(activityId))
            .and(ACTIVITY_PARTICIPATIONS.APPROVAL_STATUS.eq(ApprovalStatus.APPROVED.name))
            .and(ACTIVITY_PARTICIPATIONS.USER_ID.ne(except))
            .and(USERS.DELETED_AT.isNull),
    )

    // 그 활동의 신청자(탈퇴하지 않은 사람)와 기본 프로필(이름 · 핸들 · 사진 키, 프로필이 없으면 null). 신청 순
    override fun findApplicants(activityId: ActivityId): List<Applicant> = applicants(activityId, null)

    override fun findApplicant(activityId: ActivityId, userId: UserId): Applicant? =
        applicants(activityId, userId).singleOrNull()

    private fun applicants(activityId: ActivityId, userId: UserId?): List<Applicant> = dslContext.select(
        ACTIVITY_PARTICIPATIONS.USER_ID,
        PROFILES.HANDLE,
        PROFILES.NAME,
        PROFILES.IMAGE_KEY,
        ACTIVITY_PARTICIPATIONS.APPROVAL_STATUS,
        ACTIVITY_PARTICIPATIONS.APPLIED_AT,
        ACTIVITY_PARTICIPATIONS.DECIDED_BY,
        ACTIVITY_PARTICIPATIONS.DECIDED_AT,
        TEAM_MEMBERS.TEAM_ID,
        ACTIVITY_PARTICIPATIONS.CONFIRMATION_REQUEST,
        ACTIVITY_PARTICIPATIONS.REQUESTED_COMPLETION,
    )
        .from(ACTIVITY_PARTICIPATIONS)
        .join(USERS).on(USERS.ID.eq(ACTIVITY_PARTICIPATIONS.USER_ID))
        .leftJoin(PROFILES).on(PROFILES.USER_ID.eq(ACTIVITY_PARTICIPATIONS.USER_ID).and(PROFILES.DELETED_AT.isNull))
        // 지금 든 팀(한 활동에 팀 하나라 많아야 한 줄). participation은 team을 모르고 표만 읽는다
        .leftJoin(TEAM_MEMBERS).on(
            TEAM_MEMBERS.ACTIVITY_ID.eq(ACTIVITY_PARTICIPATIONS.ACTIVITY_ID)
                .and(TEAM_MEMBERS.USER_ID.eq(ACTIVITY_PARTICIPATIONS.USER_ID)),
        )
        .where(ACTIVITY_PARTICIPATIONS.ACTIVITY_ID.eq(activityId))
        .and(ACTIVITY_PARTICIPATIONS.APPROVAL_STATUS.isNotNull)
        .and(userId?.let(ACTIVITY_PARTICIPATIONS.USER_ID::eq) ?: noCondition())
        .and(USERS.DELETED_AT.isNull)
        .orderBy(ACTIVITY_PARTICIPATIONS.APPLIED_AT, ACTIVITY_PARTICIPATIONS.USER_ID)
        .fetch {
            Applicant(
                userId = it.value1()!!,
                handle = it.value2(),
                name = it.value3()?.ifEmpty { null } ?: it.value2(),
                imageKey = it.value4(),
                application = Application(
                    ApprovalStatus.valueOf(it.value5()!!),
                    it.value6()!!.withOffsetSameInstant(ZoneOffset.UTC),
                    it.value7(),
                    it.value8()?.withOffsetSameInstant(ZoneOffset.UTC),
                    confirmationRequest = it.value10()!!,
                    requestedCompletion = it.value11()!!,
                ),
                currentTeamId = it.value9(),
            )
        }

    // 활동 고치기가 참여 방식을 바꾸기 전에 읽는다(RecordedOptions, #117): 지원함 기록(본인 기록이든 신청이든)이 하나라도 있는지
    override fun hasApplied(activityId: ActivityId): Boolean = dslContext.fetchExists(
        ACTIVITY_PARTICIPATIONS,
        ACTIVITY_PARTICIPATIONS.ACTIVITY_ID.eq(
            activityId,
        ).and(ACTIVITY_PARTICIPATIONS.SAVE_TYPE.eq(SaveType.APPLIED.name)),
    )

    // 단계를 적지 않은 활동의 결과 키는 활동 id라 적은 단계와 겹치지 않는다
    override fun stagesWithResults(activityId: ActivityId): Set<StageId> = dslContext
        .selectDistinct(ACTIVITY_STAGE_RESULTS.STAGE_KEY)
        .from(ACTIVITY_STAGE_RESULTS)
        .where(ACTIVITY_STAGE_RESULTS.ACTIVITY_ID.eq(activityId), ACTIVITY_STAGE_RESULTS.STAGE_KEY.ne(activityId))
        .fetchSet { it.value1()!! }

    // 신청 칸(#117)과 수료 칸(V61). 읽은 기록의 값을 그대로 다시 쓴다
    private fun applicationValues(participation: Participation): Map<Field<*>, Any?> = with(participation.application) {
        mapOf(
            ACTIVITY_PARTICIPATIONS.APPROVAL_STATUS to this?.status?.name,
            ACTIVITY_PARTICIPATIONS.APPLIED_AT to this?.appliedAt,
            ACTIVITY_PARTICIPATIONS.DECIDED_BY to this?.decidedBy,
            ACTIVITY_PARTICIPATIONS.DECIDED_AT to this?.decidedAt,
            ACTIVITY_PARTICIPATIONS.COMPLETED_AT to participation.completion?.completedAt,
            ACTIVITY_PARTICIPATIONS.COMPLETION_SOURCE to participation.completion?.source?.name,
            ACTIVITY_PARTICIPATIONS.COMPLETED_BY to participation.completion?.completedBy,
            ACTIVITY_PARTICIPATIONS.TEAM_ID to participation.teamId?.takeIf { this != null },
            // 지난 활동 추가(V81): 본인 확정, 참여 확인 요청과 그 수료 여부
            ACTIVITY_PARTICIPATIONS.ATTENDED_AT to participation.attendedAt,
            ACTIVITY_PARTICIPATIONS.CONFIRMATION_REQUEST to (this?.confirmationRequest ?: false),
            ACTIVITY_PARTICIPATIONS.REQUESTED_COMPLETION to (this?.requestedCompletion ?: false),
        )
    }

    private companion object {
        const val USER_FOREIGN_KEY = "activity_participations_user_id_fkey"
    }
}
