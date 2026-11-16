package io.wid.dearby.application.recruitmentalert.required

import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import java.time.LocalDateTime
import java.time.OffsetDateTime

// "열리면 알림" 저장소(recruitment_alerts): 회원과 활동마다 한 행. 구현은 adaptor/persistence
interface RecruitmentAlertRepository {

    /**
     * 알림을 건다. 이미 걸었으면 그대로 둔다.
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     * @throws NotFoundException 그 사이 활동이 지워졌을 때
     */
    @Throws(AuthenticationFailedException::class, NotFoundException::class)
    fun save(userId: UserId, activityId: ActivityId, at: OffsetDateTime)

    // 건 알림을 지운다. 지운 행이 있으면 true(보낼 때는 이 값이 true인 쪽만 보낸다: 동시에 돌아도 한 번만 나간다)
    fun delete(userId: UserId, activityId: ActivityId): Boolean

    // activityIds 가운데 그 회원이 알림을 건 활동
    fun findAlerted(userId: UserId, activityIds: Collection<ActivityId>): Set<ActivityId>

    // 그 활동에 알림을 건 회원 수(탈퇴한 회원은 뺀다)
    fun count(activityId: ActivityId): Int

    // 더 기다릴 것이 없는 행: 활동이 모집 예정이 아니게 된 것(모집이 시작됐거나, 닫았거나, 모집 기간이 없어졌다)을 limit개까지.
    // now는 서울 벽시계 시각(분까지)
    fun findSettled(now: LocalDateTime, limit: Int): List<Pair<UserId, ActivityId>>

    // before 전에 탈퇴한 계정이 건 알림을 지우고 그 수를 돌려준다
    fun deleteOfUsersWithdrawnBefore(before: OffsetDateTime): Int
}
