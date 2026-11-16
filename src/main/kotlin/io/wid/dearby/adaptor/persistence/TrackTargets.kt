package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_SCHEDULE_ALSO_TRACKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACK_GROUPS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACK_SKIPS
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.TrackId
import org.jooq.DSLContext
import org.jooq.impl.DSL.select

// 짝지은 항목(activity_schedule_also_tracks)과 건너뛰는 일정(activity_track_skips, V56). 활동 저장소가 활동을 읽고 쓸 때 부른다.
// 다른 표가 가리키지 않는 표시라 고칠 때는 그 활동의 것을 모두 지우고 다시 넣는다
internal object TrackTargets {

    fun alsoTracks(dslContext: DSLContext, trackIds: Collection<TrackId>): Map<ScheduleId, List<TrackId>> =
        dslContext.selectFrom(ACTIVITY_SCHEDULE_ALSO_TRACKS)
            .where(ACTIVITY_SCHEDULE_ALSO_TRACKS.TRACK_ID.`in`(trackIds))
            .fetchGroups({ it.scheduleId!! }, { it.trackId!! })

    fun skips(dslContext: DSLContext, trackIds: Collection<TrackId>): Map<TrackId, List<ScheduleId>> =
        dslContext.selectFrom(ACTIVITY_TRACK_SKIPS)
            .where(ACTIVITY_TRACK_SKIPS.TRACK_ID.`in`(trackIds))
            .fetchGroups({ it.trackId!! }, { it.scheduleId!! })

    // 항목 · 일정 행을 모두 넣은 뒤에 부른다
    fun save(dslContext: DSLContext, activity: Activity) {
        val tracksOfActivity = select(ACTIVITY_TRACKS.ID).from(ACTIVITY_TRACKS).where(
            ACTIVITY_TRACKS.GROUP_ID.`in`(
                select(ACTIVITY_TRACK_GROUPS.ID).from(ACTIVITY_TRACK_GROUPS)
                    .where(ACTIVITY_TRACK_GROUPS.ACTIVITY_ID.eq(activity.id)),
            ),
        )
        dslContext.deleteFrom(ACTIVITY_SCHEDULE_ALSO_TRACKS)
            .where(
                ACTIVITY_SCHEDULE_ALSO_TRACKS.SCHEDULE_ID.`in`(
                    select(ACTIVITY_SCHEDULES.ID).from(ACTIVITY_SCHEDULES)
                        .where(ACTIVITY_SCHEDULES.TRACK_ID.`in`(tracksOfActivity)),
                ),
            )
            .execute()
        dslContext.deleteFrom(
            ACTIVITY_TRACK_SKIPS,
        ).where(ACTIVITY_TRACK_SKIPS.TRACK_ID.`in`(tracksOfActivity)).execute()
        activity.trackGroups.flatMap { it.tracks }.forEach { track ->
            track.overrides.schedules.forEach { trackSchedule ->
                trackSchedule.alsoTrackIds.forEach { alsoTrackId ->
                    dslContext.insertInto(ACTIVITY_SCHEDULE_ALSO_TRACKS)
                        .set(ACTIVITY_SCHEDULE_ALSO_TRACKS.SCHEDULE_ID, trackSchedule.schedule.id)
                        .set(ACTIVITY_SCHEDULE_ALSO_TRACKS.TRACK_ID, alsoTrackId)
                        .execute()
                }
            }
            track.overrides.skips.forEach { scheduleId ->
                dslContext.insertInto(ACTIVITY_TRACK_SKIPS)
                    .set(ACTIVITY_TRACK_SKIPS.TRACK_ID, track.id)
                    .set(ACTIVITY_TRACK_SKIPS.SCHEDULE_ID, scheduleId)
                    .execute()
            }
        }
    }
}
