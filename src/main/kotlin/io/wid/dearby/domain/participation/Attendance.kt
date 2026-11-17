package io.wid.dearby.domain.participation

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.JoinMode
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.activity.TrackId
import java.time.OffsetDateTime

// "참여했어요"(docs/api/participation.md "지난 활동 추가", 계약 05 "지난 활동 추가"): 끝난 활동 · 지난 기수까지 참가 확정으로 담는다.
// 수집한 활동(바깥 신청)은 본인 기록의 참가 확정(attendedAt, "본인이 기록함")과 수료 본인 기록이고, 호스트가 연 활동(앱 참여)은 본인이 확정을
// 만들 수 없어 호스트에게 참여 확인 요청(신청 칸을 같이 쓰는 대기, confirmationRequest)을 낸다

/**
 * "참여했어요". current는 지금 기록(없으면 null), trackIds가 null이면 고른 구분을 그대로 둔다. event는 프로그램이 이벤트 종류인지,
 * recruitment는 지금 모집 상태다. completed는 수료했는지(이벤트에는 없다).
 * - 수집한 활동: 지원함 + 참가 확정(처음 누른 때) + 수료 본인 기록(completed가 false면 본인 기록 수료를 지운다).
 * - 호스트가 연 활동: 신청이 없으면 참여 확인 요청(대기)을 낸다. 이미 낸 요청이면 고른 구분 · 수료 여부만 바꾼다. 확정된 신청이면 그대로다.
 * @throws ConflictException 이벤트에 수료(NOT_PROGRAM), 모집 중인 호스트 활동(USE_APPLICATION: 참여 신청으로 한다),
 *   대기 중인 참여 신청(APPLICATION_EXISTS), 거절된 신청 · 요청(APPLICATION_REJECTED)
 */
@Throws(ConflictException::class)
fun Participation.Companion.attend(
    current: Participation?,
    userId: UserId,
    activity: Activity,
    trackIds: Collection<TrackId>?,
    completed: Boolean,
    event: Boolean,
    recruitment: RecruitmentStatus,
    at: OffsetDateTime,
): Participation {
    if (event && completed) {
        throw ConflictException("이벤트에는 수료가 없습니다", "Completion on event: ${activity.id}", "NOT_PROGRAM")
    }
    val base = current ?: create(userId, activity, SaveType.APPLIED, trackIds.orEmpty(), at)
    // 고른 구분 바꾸기(담기와 같은 검사). 확정된 신청은 바꾸지 않으므로 필요한 곳에서만 부른다
    val chosen = { if (trackIds == null) base else base.save(activity, SaveType.APPLIED, trackIds) }
    if (activity.joining.mode == JoinMode.EXTERNAL) {
        val completion = when {
            !completed -> base.completion?.takeUnless { it.source == CompletionSource.SELF }
            else -> base.completion ?: Completion(at, CompletionSource.SELF, userId)
        }
        return chosen().copy(saveType = SaveType.APPLIED, attendedAt = base.attendedAt ?: at, completion = completion)
    }
    return base.requestConfirmation(activity, chosen, completed, recruitment, at)
}

// 호스트가 연 활동의 "참여했어요": 신청이 없으면 참여 확인 요청(대기)을 내고, 이미 낸 요청이면 수료 여부만 바꾼다. 확정된 신청은 그대로다
private fun Participation.requestConfirmation(
    activity: Activity,
    chosen: () -> Participation,
    completed: Boolean,
    recruitment: RecruitmentStatus,
    at: OffsetDateTime,
): Participation {
    val application = application
    return when {
        application == null && recruitment == RecruitmentStatus.OPEN -> throw ConflictException(
            "모집 중인 활동은 참여 신청으로 지원합니다",
            "Attend open app join activity: ${activity.id}",
            "USE_APPLICATION",
        )

        application == null -> chosen().copy(
            saveType = SaveType.APPLIED,
            application = Application(
                ApprovalStatus.PENDING,
                at,
                null,
                null,
                confirmationRequest = true,
                requestedCompletion = completed,
            ),
            completion = null,
        )

        application.status == ApprovalStatus.REJECTED -> throw ConflictException(
            "거절된 신청입니다",
            "Attend rejected: ${activity.id} $userId",
            "APPLICATION_REJECTED",
        )

        application.status == ApprovalStatus.APPROVED -> this

        application.confirmationRequest -> chosen().copy(
            application = application.copy(requestedCompletion = completed),
        )

        else -> throw ConflictException(
            "참여 신청이 대기 중입니다",
            "Attend with pending application: ${activity.id} $userId",
            "APPLICATION_EXISTS",
        )
    }
}

/**
 * "참여했어요"를 거둔다(수집한 활동). 참가 확정과 수료 본인 기록을 지운다. 지원함 기록과 단계 기록은 남는다.
 * @throws ConflictException 호스트가 연 활동(APP_JOIN_ACTIVITY: 요청 취소는 내 활동에서 빼기)
 */
@Throws(ConflictException::class)
fun Participation.unattend(activity: Activity): Participation {
    if (activity.joining.mode != JoinMode.EXTERNAL) {
        throw ConflictException(
            "호스트가 연 활동의 참여 확인 요청은 내 활동에서 빼서 취소합니다",
            "Unattend app join: $activityId",
            "APP_JOIN_ACTIVITY",
        )
    }
    return copy(attendedAt = null, completion = completion?.takeUnless { it.source == CompletionSource.SELF })
}

/**
 * 호스트가 참여 확인 요청을 확인(APPROVED) · 거절(REJECTED)한다. 확인하면 확정된 참가자가 되고, completed(null이면 요청한 대로)가
 * true이고 이벤트가 아니면 호스트 수료 표시를 붙인다. 거절하면 수료 표시를 지운다. 정원은 보지 않는다(이미 참여한 사람을 확인한다).
 * @throws NotFoundException 참여 확인 요청이 아닐 때(CONFIRMATION_REQUEST_NOT_FOUND)
 */
@Throws(NotFoundException::class)
fun Participation.decideConfirmation(
    status: ApprovalStatus,
    completed: Boolean?,
    event: Boolean,
    by: UserId,
    at: OffsetDateTime,
): Participation {
    val current = application?.takeIf { it.confirmationRequest } ?: throw NotFoundException(
        "참여 확인 요청을 찾을 수 없습니다",
        "Confirmation request not found: $activityId $userId",
        "CONFIRMATION_REQUEST_NOT_FOUND",
    )
    require(status != ApprovalStatus.PENDING) { "대기로는 되돌리지 않는다" }
    val decided = if (status ==
        current.status
    ) {
        current
    } else {
        current.copy(status = status, decidedBy = by, decidedAt = at)
    }
    val completion = when {
        status != ApprovalStatus.APPROVED || event -> null
        completed ?: current.requestedCompletion -> completion ?: Completion(at, CompletionSource.HOST, by)
        else -> null
    }
    return copy(application = decided, completion = completion)
}
