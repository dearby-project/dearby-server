package io.wid.dearby.application.timetable.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.timetable.Timetable
import io.wid.dearby.domain.timetable.TimetableItemId
import java.time.OffsetDateTime

// 시간표 저장소(활동의 기본 보기와 시간표 항목, 항목의 대상 항목). 구현은 adaptor/persistence
interface TimetableRepository {

    // 그 활동들의 시간표. 항목이 없고 기본 보기도 정하지 않은 활동은 빈 시간표(목록 보기)다. 항목은 보낸 순서다
    fun find(activityIds: Collection<ActivityId>): Map<ActivityId, Timetable>

    // 시간표를 통째로 바꾼다. id가 같은 항목은 그 행을 고치고(담은 기록이 남는다) 새 id는 넣고 넘긴 시간표에 없는 항목은 지운다.
    // 시각은 application이 정해 넘긴다
    fun save(timetable: Timetable, at: OffsetDateTime)

    // 그 항목이 딸린 활동의 id. 없는 항목이면 null
    fun findActivityId(itemId: TimetableItemId): ActivityId?

    // 그 사용자가 그 활동들에서 담은 항목의 id
    fun findPicks(userId: UserId, activityIds: Collection<ActivityId>): Set<TimetableItemId>

    // 항목을 담는다(이미 담았으면 그대로다). 시각은 application이 정해 넘긴다
    fun pick(userId: UserId, itemId: TimetableItemId, at: OffsetDateTime)

    // 담은 항목을 뺀다(담지 않았으면 아무 일도 없다)
    fun unpick(userId: UserId, itemId: TimetableItemId)
}
