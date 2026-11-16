package io.wid.dearby.application.contactshare.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import java.time.OffsetDateTime

// 참가자 목록에서 공유의 저장소(activity_contact_share_settings, activity_contact_shares, activity_contact_share_asks). 구현은 adaptor/persistence
interface ContactShareRepository {

    // 호스트가 켰는지(행이 없으면 false)
    fun isEnabled(activityId: ActivityId): Boolean

    fun saveEnabled(activityId: ActivityId, enabled: Boolean, by: UserId, at: OffsetDateTime)

    // 목록에 나 보이기를 켠다. 이미 켰으면 그대로. 참가 기록이 없으면 false
    fun show(userId: UserId, activityId: ActivityId, at: OffsetDateTime): Boolean

    fun hide(userId: UserId, activityId: ActivityId)

    fun isShown(userId: UserId, activityId: ActivityId): Boolean

    // 그 활동에서 목록에 나 보이기를 켠 사람들(켠 순)
    fun findShown(activityId: ActivityId): List<UserId>

    // "처음 들어가면 묻기"를 물었다고 남긴다(activity_contact_share_asks). 이미 남겼으면 그대로. 참가 기록이 없으면 false
    fun markAsked(userId: UserId, activityId: ActivityId, at: OffsetDateTime): Boolean

    fun isAsked(userId: UserId, activityId: ActivityId): Boolean

    // 두 사람이 함께 목록에 보이게 켠 활동들
    fun findSharedTogether(a: UserId, b: UserId): List<ActivityId>
}
