package io.wid.dearby.application.activity.required

import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.StageId
import io.wid.dearby.domain.activity.StatusOptionId

// 사용자가 일정에서 고른 상태 선택지(참가 기록의 단계 기록, #104). 활동 고치기가 고른 사람이 있는 일정·선택지를 지키려고 읽는다.
// activity는 참가 기록을 모르므로 거꾸로 참조하는 포트로 두고 참가 기록 저장소(adaptor/persistence)가 구현한다
interface RecordedOptions {
    // scheduleIds 가운데 고른 사람이 있는 일정과 그 일정에서 고른 선택지 id들. 고른 사람이 없는 일정은 빠진다
    fun find(scheduleIds: Collection<ScheduleId>): Map<ScheduleId, Set<StatusOptionId>>

    // 그 활동에 지원함 기록(본인 기록이나 앱 참여 신청)이 있는지(#117). 있으면 참여 방식을 바꾸지 않는다
    fun hasApplied(activityId: ActivityId): Boolean

    // 그 활동에서 호스트가 지원자에게 결과를 정한(표시하거나 발표한) 선발 단계의 id(선발 결과 발표, V60). 있으면 그 단계를 지우지 않는다
    fun stagesWithResults(activityId: ActivityId): Set<StageId>
}
