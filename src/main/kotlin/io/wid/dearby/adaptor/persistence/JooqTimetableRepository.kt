package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.TimetableItemsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TIMETABLES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACK_GROUPS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.TIMETABLE_ITEMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.TIMETABLE_ITEM_PICKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.TIMETABLE_ITEM_TRACKS
import io.wid.dearby.application.timetable.required.TimetableRepository
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.timetable.DayTime
import io.wid.dearby.domain.timetable.Speaker
import io.wid.dearby.domain.timetable.Timetable
import io.wid.dearby.domain.timetable.TimetableItem
import io.wid.dearby.domain.timetable.TimetableItemId
import io.wid.dearby.domain.timetable.TimetableItemKind
import io.wid.dearby.domain.timetable.TimetablePart
import io.wid.dearby.domain.timetable.TimetableView
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.JSONB
import org.jooq.impl.DSL.select
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

// 시간표(activity_timetables · timetable_items · timetable_item_tracks, V58). 발표자와 파트는 글자로만 적는 목록이라 JSON 칸에 둔다.
// 고치기는 항목 행을 지우고 다시 넣지 않는다: id가 같은 행은 값만 고쳐(upsert) 그 항목을 담은 기록(timetable_item_picks)이 남게 한다.
// 여러 표에 쓰는 일은 TimetableService의 트랜잭션 안에서 돈다
@Repository
class JooqTimetableRepository(private val dslContext: DSLContext, private val jsonMapper: JsonMapper) :
    TimetableRepository {

    override fun find(activityIds: Collection<ActivityId>): Map<ActivityId, Timetable> {
        val views = dslContext.selectFrom(ACTIVITY_TIMETABLES)
            .where(ACTIVITY_TIMETABLES.ACTIVITY_ID.`in`(activityIds))
            .fetchMap({ it.activityId!! }, { TimetableView.valueOf(it.view!!) })
        // 대상 항목은 묶음 순서, 묶음 안에서는 항목 순서로 읽는다
        val targets: Map<TimetableItemId, List<TrackId>> = dslContext
            .select(TIMETABLE_ITEM_TRACKS.ITEM_ID, TIMETABLE_ITEM_TRACKS.TRACK_ID)
            .from(TIMETABLE_ITEM_TRACKS)
            .join(ACTIVITY_TRACKS).on(ACTIVITY_TRACKS.ID.eq(TIMETABLE_ITEM_TRACKS.TRACK_ID))
            .join(ACTIVITY_TRACK_GROUPS).on(ACTIVITY_TRACK_GROUPS.ID.eq(ACTIVITY_TRACKS.GROUP_ID))
            .where(TIMETABLE_ITEM_TRACKS.ITEM_ID.`in`(itemsOf(activityIds)))
            .orderBy(ACTIVITY_TRACK_GROUPS.POSITION, ACTIVITY_TRACKS.POSITION)
            .fetchGroups({ it.value1()!! }, { it.value2()!! })
        val items = dslContext.selectFrom(TIMETABLE_ITEMS)
            .where(TIMETABLE_ITEMS.ACTIVITY_ID.`in`(activityIds))
            .orderBy(TIMETABLE_ITEMS.POSITION)
            .fetchGroups({ it.activityId!! }, { it.toItem(targets[it.id].orEmpty()) })
        return activityIds.associateWith { Timetable(it, views[it] ?: TimetableView.LIST, items[it].orEmpty()) }
    }

    override fun save(timetable: Timetable, at: OffsetDateTime) {
        dslContext.insertInto(ACTIVITY_TIMETABLES)
            .set(ACTIVITY_TIMETABLES.ACTIVITY_ID, timetable.activityId)
            .set(ACTIVITY_TIMETABLES.VIEW, timetable.view.name)
            .set(ACTIVITY_TIMETABLES.UPDATED_AT, at)
            .onConflict(ACTIVITY_TIMETABLES.ACTIVITY_ID)
            .doUpdate()
            .set(ACTIVITY_TIMETABLES.VIEW, timetable.view.name)
            .set(ACTIVITY_TIMETABLES.UPDATED_AT, at)
            .execute()
        dslContext.deleteFrom(TIMETABLE_ITEMS)
            .where(
                TIMETABLE_ITEMS.ACTIVITY_ID.eq(timetable.activityId),
                TIMETABLE_ITEMS.ID.notIn(timetable.items.map { it.id }),
            )
            .execute()
        dslContext.deleteFrom(TIMETABLE_ITEM_TRACKS)
            .where(TIMETABLE_ITEM_TRACKS.ITEM_ID.`in`(itemsOf(listOf(timetable.activityId))))
            .execute()
        timetable.items.forEachIndexed { position, item ->
            val values = values(item, position, at)
            // 고칠 행은 이 활동의 항목만이다(TimetableService가 본문의 id를 이 활동의 항목에서 찾았고 where가 다시 지킨다)
            val saved = dslContext.insertInto(TIMETABLE_ITEMS)
                .set(TIMETABLE_ITEMS.ID, item.id)
                .set(TIMETABLE_ITEMS.ACTIVITY_ID, timetable.activityId)
                .set(TIMETABLE_ITEMS.CREATED_AT, at)
                .set(values)
                .onConflict(TIMETABLE_ITEMS.ID)
                .doUpdate()
                .set(values)
                .where(TIMETABLE_ITEMS.ACTIVITY_ID.eq(timetable.activityId))
                .execute()
            check(saved == 1) { "Timetable item ${item.id} belongs to another activity" }
            item.trackIds.forEach { track ->
                dslContext.insertInto(TIMETABLE_ITEM_TRACKS)
                    .set(TIMETABLE_ITEM_TRACKS.ITEM_ID, item.id)
                    .set(TIMETABLE_ITEM_TRACKS.TRACK_ID, track)
                    .execute()
            }
        }
    }

    override fun findActivityId(itemId: TimetableItemId): ActivityId? = dslContext
        .select(TIMETABLE_ITEMS.ACTIVITY_ID)
        .from(TIMETABLE_ITEMS)
        .where(TIMETABLE_ITEMS.ID.eq(itemId))
        .fetchOne()
        ?.value1()

    override fun findPicks(userId: UserId, activityIds: Collection<ActivityId>): Set<TimetableItemId> = dslContext
        .select(TIMETABLE_ITEM_PICKS.ITEM_ID)
        .from(TIMETABLE_ITEM_PICKS)
        .where(TIMETABLE_ITEM_PICKS.USER_ID.eq(userId), TIMETABLE_ITEM_PICKS.ITEM_ID.`in`(itemsOf(activityIds)))
        .fetch { it.value1()!! }
        .toSet()

    override fun pick(userId: UserId, itemId: TimetableItemId, at: OffsetDateTime) {
        dslContext.insertInto(TIMETABLE_ITEM_PICKS)
            .set(TIMETABLE_ITEM_PICKS.USER_ID, userId)
            .set(TIMETABLE_ITEM_PICKS.ITEM_ID, itemId)
            .set(TIMETABLE_ITEM_PICKS.CREATED_AT, at)
            .onConflictDoNothing()
            .execute()
    }

    override fun unpick(userId: UserId, itemId: TimetableItemId) {
        dslContext.deleteFrom(TIMETABLE_ITEM_PICKS)
            .where(TIMETABLE_ITEM_PICKS.USER_ID.eq(userId), TIMETABLE_ITEM_PICKS.ITEM_ID.eq(itemId))
            .execute()
    }

    private fun itemsOf(activityIds: Collection<ActivityId>) =
        select(TIMETABLE_ITEMS.ID).from(TIMETABLE_ITEMS).where(TIMETABLE_ITEMS.ACTIVITY_ID.`in`(activityIds))

    private fun values(item: TimetableItem, position: Int, at: OffsetDateTime): Map<Field<*>, Any?> = mapOf(
        TIMETABLE_ITEMS.SCHEDULE_ID to item.scheduleId,
        TIMETABLE_ITEMS.POSITION to position,
        TIMETABLE_ITEMS.KIND to item.kind.name,
        TIMETABLE_ITEMS.TITLE to item.title,
        TIMETABLE_ITEMS.DESCRIPTION to item.description,
        TIMETABLE_ITEMS.START_DAY to item.start.day,
        TIMETABLE_ITEMS.START_TIME to item.start.time,
        TIMETABLE_ITEMS.END_DAY to item.end.day,
        TIMETABLE_ITEMS.END_TIME to item.end.time,
        TIMETABLE_ITEMS.PLACE_NAME to item.place?.name,
        TIMETABLE_ITEMS.PLACE_ADDRESS to item.place?.address,
        TIMETABLE_ITEMS.PLACE_LAT to item.place?.lat,
        TIMETABLE_ITEMS.PLACE_LNG to item.place?.lng,
        TIMETABLE_ITEMS.ONLINE_URL to item.onlineUrl,
        TIMETABLE_ITEMS.LABEL to item.label,
        TIMETABLE_ITEMS.AUDIENCE to item.audience,
        TIMETABLE_ITEMS.SOURCE_URL to item.sourceUrl,
        TIMETABLE_ITEMS.COLLECTED to item.collected,
        TIMETABLE_ITEMS.TAGS to item.tags.toTypedArray(),
        TIMETABLE_ITEMS.SPEAKERS to JSONB.valueOf(jsonMapper.writeValueAsString(item.speakers.map(::StoredSpeaker))),
        TIMETABLE_ITEMS.PARTS to JSONB.valueOf(
            jsonMapper.writeValueAsString(
                item.parts.map { StoredPart(it.title, it.description, it.speakers.map(::StoredSpeaker)) },
            ),
        ),
        TIMETABLE_ITEMS.UPDATED_AT to at,
    )

    private fun TimetableItemsRecord.toItem(trackIds: List<TrackId>) = TimetableItem(
        id = id!!,
        scheduleId = scheduleId,
        kind = TimetableItemKind.valueOf(kind!!),
        title = title!!,
        description = description,
        start = DayTime(startDay!!, startTime!!),
        end = DayTime(endDay!!, endTime!!),
        place = Place.create(placeName, placeAddress, null, placeLat, placeLng),
        onlineUrl = onlineUrl,
        trackIds = trackIds,
        tags = tags!!.map { it!! },
        label = label,
        audience = audience,
        speakers = jsonMapper.readValue(speakers!!.data(), Array<StoredSpeaker>::class.java).map { it.toSpeaker() },
        parts = jsonMapper.readValue(parts!!.data(), Array<StoredPart>::class.java).map { part ->
            TimetablePart(part.title, part.description, part.speakers.map { it.toSpeaker() })
        },
        sourceUrl = sourceUrl,
        collected = collected!!,
    )

    // JSON 칸에 적는 모양(도메인 타입의 칸 이름이 바뀌어도 저장된 글이 읽히게 따로 둔다)
    private data class StoredSpeaker(
        val name: String,
        val affiliation: String?,
        val bio: String?,
        val imageUrl: String?,
    ) {
        constructor(speaker: Speaker) : this(speaker.name, speaker.affiliation, speaker.bio, speaker.imageUrl)

        fun toSpeaker() = Speaker(name, affiliation, bio, imageUrl)
    }

    private data class StoredPart(val title: String, val description: String?, val speakers: List<StoredSpeaker>)
}
