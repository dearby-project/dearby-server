package io.wid.dearby.domain.participation

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.JoinMode
import java.time.LocalDateTime
import java.time.OffsetDateTime

// 수료(docs/api/participation.md "수료", 계약 "수료"): 프로그램을 끝까지 마쳤다는 표시. 신청 상태가 아니라 확정된 신청에 붙는 표시이고
// 이벤트에는 없다. 호스트가 연 활동(앱 참여)은 호스트가 표시하고, 수집한 활동(바깥 신청)은 참가자가 본인 기록으로 남긴다("본인이 기록함")
data class Completion(val completedAt: OffsetDateTime, val source: CompletionSource, val completedBy: UserId?)

// DB(activity_participations.completion_source)·JSON에 이름 그대로 쓴다
enum class CompletionSource {
    HOST, // 호스트가 표시
    SELF, // 본인 기록
}

/**
 * 호스트가 수료로 표시한다(이미 수료면 그대로). event는 그 활동의 프로그램이 이벤트 종류인지, now는 서울 벽시계 시각이다.
 * @throws ConflictException 이벤트일 때(NOT_PROGRAM), 앱 참여 활동이 아닐 때(NOT_APP_JOIN), 확정된 참가자가 아닐 때(NOT_CONFIRMED),
 *   활동 기간이 시작되지 않았을 때(PROGRAM_NOT_STARTED)
 */
@Throws(ConflictException::class)
fun Participation.complete(
    activity: Activity,
    event: Boolean,
    by: UserId,
    at: OffsetDateTime,
    now: LocalDateTime,
): Participation {
    requireProgram(event)
    if (activity.joining.mode == JoinMode.EXTERNAL) {
        throw ConflictException("수집한 활동의 수료는 본인이 기록합니다", "Host completion on external: $activityId", "NOT_APP_JOIN")
    }
    if (application?.status != ApprovalStatus.APPROVED) {
        throw ConflictException("참가가 확정된 사람만 수료로 표시합니다", "Not confirmed: $activityId $userId", "NOT_CONFIRMED")
    }
    val start = activity.resolve(trackIds).period.from
    if (start != null && now < start.date.atTime(start.time ?: java.time.LocalTime.MIN)) {
        throw ConflictException(
            "프로그램이 시작한 뒤에 수료로 표시합니다",
            "Program not started: $activityId",
            "PROGRAM_NOT_STARTED",
        )
    }
    return if (completion != null) this else copy(completion = Completion(at, CompletionSource.HOST, by))
}

/**
 * 본인 기록으로 수료를 남긴다(수집한 활동). participant는 그 사람이 참가자인지(ParticipationState.participant)다.
 * @throws ConflictException 이벤트일 때(NOT_PROGRAM), 앱 참여 활동일 때(APP_JOIN_ACTIVITY), 참가자가 아닐 때(NOT_PARTICIPANT)
 */
@Throws(ConflictException::class)
fun Participation.completeSelf(
    activity: Activity,
    event: Boolean,
    participant: Boolean,
    at: OffsetDateTime,
): Participation {
    requireProgram(event)
    if (activity.joining.mode != JoinMode.EXTERNAL) {
        throw ConflictException(
            "앱에서 참여한 활동의 수료는 호스트가 표시합니다",
            "Self completion on app join: $activityId",
            "APP_JOIN_ACTIVITY",
        )
    }
    if (!participant) {
        throw ConflictException("합격으로 남긴 활동에만 수료를 남길 수 있습니다", "Not participant: $activityId", "NOT_PARTICIPANT")
    }
    return if (completion != null) this else copy(completion = Completion(at, CompletionSource.SELF, userId))
}

private fun Participation.requireProgram(event: Boolean) {
    if (event) throw ConflictException("이벤트에는 수료가 없습니다", "Completion on event: $activityId", "NOT_PROGRAM")
}
