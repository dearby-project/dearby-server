package io.wid.dearby.application.participation.required

import io.wid.dearby.application.participation.Applicant
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.participation.Participation
import io.wid.dearby.domain.participation.ResultNotice
import io.wid.dearby.domain.participation.StageRecord
import java.time.OffsetDateTime

// 참가 기록 저장소(참가 기록, 고른 구분, 단계 기록). 구현은 adaptor/persistence
@Suppress("TooManyFunctions") // 함수 하나가 쿼리 하나다(구현과 같다)
interface ParticipationRepository {

    // 그 사용자의 참가 기록 전부(캘린더에만 넣은 것 포함). 순서는 정하지 않는다
    fun findAll(userId: UserId): List<Participation>

    fun find(userId: UserId, activityId: ActivityId): Participation?

    // 단계 기록을 쓰기 전에 참가 기록 행을 잠그고(select for update) 읽는다. 같은 사용자의 빼기·바꾸기와 차례가 정해진다
    fun findForUpdate(userId: UserId, activityId: ActivityId): Participation?

    /**
     * 담은 방식과 고른 구분을 저장한다(없으면 넣고 있으면 바꾼다. 처음 담은 시각은 그대로 둔다). 단계 기록은 건드리지 않는다.
     * 같은 사용자가 같은 활동을 동시에 담으면 차례로 저장되어 나중 것이 남는다.
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(AuthenticationFailedException::class)
    fun save(participation: Participation, at: OffsetDateTime)

    // 참가 기록을 지운다(고른 구분과 단계 기록도 함께). 없으면 false
    fun delete(userId: UserId, activityId: ActivityId): Boolean

    // 찜(BOOKMARKED)인 참가 기록만 지운다(고른 구분도 함께). 찜이 아니거나 없으면 false
    fun deleteBookmark(userId: UserId, activityId: ActivityId): Boolean

    // 그 사용자가 찜한 활동과 찜한 때(행의 updated_at)
    fun findBookmarks(userId: UserId): Map<ActivityId, OffsetDateTime>

    // 그 활동의 승인된 신청 수(탈퇴한 사람과 except는 빼고, #117 정원)
    fun countApproved(activityId: ActivityId, except: UserId): Int

    // 그 활동의 신청자(탈퇴한 사람은 빼고) 신청 순(#117)
    fun findApplicants(activityId: ActivityId): List<Applicant>

    // 그 활동의 그 사람 신청(탈퇴했거나 신청이 아니면 null)
    fun findApplicant(activityId: ActivityId, userId: UserId): Applicant?

    // 그 활동의 앱 참여 신청 기록 전부(탈퇴한 사람은 빼고, 고른 구분 · 단계 결과 포함). forUpdate면 행을 잠근다(발표)
    fun findApplications(activityId: ActivityId, forUpdate: Boolean): List<Participation>

    // 그 활동의 결과를 알리는 방식(행이 없으면 IMMEDIATE)
    fun findResultNotice(activityId: ActivityId): ResultNotice

    fun saveResultNotice(activityId: ActivityId, resultNotice: ResultNotice)

    // 단계 기록 하나를 넣거나 바꾼다
    fun saveRecord(userId: UserId, activityId: ActivityId, stageRecord: StageRecord)

    fun deleteRecord(userId: UserId, scheduleId: ScheduleId)

    // before 전에 탈퇴한 계정의 참가 기록을 지운다(고른 구분과 단계 기록도 함께). 지운 참가 기록의 수
    fun deleteOfUsersWithdrawnBefore(before: OffsetDateTime): Int
}
