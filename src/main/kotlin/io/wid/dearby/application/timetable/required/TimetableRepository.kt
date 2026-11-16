package io.wid.dearby.application.timetable.required

import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.timetable.Timetable
import java.time.OffsetDateTime

// 시간표 저장소(활동의 기본 보기와 시간표 항목, 항목의 대상 항목). 구현은 adaptor/persistence
interface TimetableRepository {

    // 그 활동들의 시간표. 항목이 없고 기본 보기도 정하지 않은 활동은 빈 시간표(목록 보기)다. 항목은 보낸 순서다
    fun find(activityIds: Collection<ActivityId>): Map<ActivityId, Timetable>

    // 시간표를 통째로 바꾼다. id가 같은 항목은 그 행을 고치고(담은 기록이 남는다) 새 id는 넣고 넘긴 시간표에 없는 항목은 지운다.
    // 시각은 application이 정해 넘긴다
    fun save(timetable: Timetable, at: OffsetDateTime)
}
