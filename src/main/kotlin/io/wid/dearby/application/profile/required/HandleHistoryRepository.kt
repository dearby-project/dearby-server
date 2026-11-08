package io.wid.dearby.application.profile.required

import io.wid.dearby.domain.UserId
import java.time.OffsetDateTime

// 옛 핸들 기록(handle_history) 저장소: 바꾸기 전 핸들과 그 주인, 놓은 시각. 구현은 adaptor/persistence
interface HandleHistoryRepository {

    // 놓은 핸들을 남긴다. 같은 핸들의 기록(막는 기간이 지난 것)이 있으면 주인과 시각을 바꾼다
    fun save(handle: String, userId: UserId, releasedAt: OffsetDateTime)

    // releasedAfter 뒤에 그 핸들을 놓은 사용자(아직 막혀 있는 옛 핸들의 주인). 없으면 null
    fun findOwner(handle: String, releasedAfter: OffsetDateTime): UserId?

    // 그 사용자가 놓았던 핸들의 기록을 지운다(주인이 되찾았을 때)
    fun delete(handle: String, userId: UserId)
}
