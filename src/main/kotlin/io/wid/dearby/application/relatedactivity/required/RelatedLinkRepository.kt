package io.wid.dearby.application.relatedactivity.required

import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.relatedactivity.RelatedLink

// 관련 활동 저장소(activity_related_links): 활동마다 한 행. 구현은 adaptor/persistence
interface RelatedLinkRepository {

    fun find(activityId: ActivityId): RelatedLink?

    // 연결을 저장한다(있으면 바꾼다)
    @Throws(NotFoundException::class)
    fun save(link: RelatedLink)

    // 연결을 지운다. 지운 행이 있으면 true
    fun delete(activityId: ActivityId): Boolean

    // 그 활동(targetActivityId)이나 시리즈(targetProgramId)를 가리키는 연결. 둘 다 null이면 빈 목록
    fun findPointingTo(targetActivityId: ActivityId?, targetProgramId: ProgramId?): List<RelatedLink>
}
