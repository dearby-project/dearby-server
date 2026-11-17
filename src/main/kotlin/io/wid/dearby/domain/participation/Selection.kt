package io.wid.dearby.domain.participation

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.StageId
import io.wid.dearby.domain.activity.TrackId
import java.time.OffsetDateTime
import java.util.UUID

// 선발 결과 발표(docs/api/participation.md "선발 결과 발표", 계약 "결과를 알리는 방식" · "선발 단계" · "트랙마다 다른 선발 과정").
// 앱에서 신청받는 활동에서 호스트가 단계마다 지원자에게 합격 · 불합격을 표시하고(StageResult, 발표 전에는 지원자에게 보이지 않는다)
// 발표하면 반영한다: 합격은 다음 단계로, 마지막 단계의 합격은 확정(APPROVED), 불합격은 거절(REJECTED, 어느 단계에서 끝났는지 남는다).
// 단계는 활동에 적은 선발 단계(Activity.stages) 가운데 그 사람(고른 구분)에게 맞는 것이다(건너뛰는 단계는 빠진다). 단계를 적지 않은 활동은
// 단계가 하나다(계약 "단계를 나누지 않은 활동은 단계가 하나인 것으로 봅니다"): 그 단계의 키는 활동 id다

// 단계 하나: key는 결과를 붙이는 값(적은 단계의 id, 단계가 하나인 활동은 활동 id), stageId · name은 적은 단계의 것(단계가 하나면 null)
data class DecisionStage(val key: UUID, val stageId: StageId?, val name: String?)

// 호스트가 정한 결과. DB(activity_stage_results.outcome)·JSON에 이름 그대로 쓴다
enum class StageOutcome { PASSED, FAILED }

// 결과를 알리는 방식(계약 "결과를 알리는 방식"). DB(activity_selection_settings.result_notice)·JSON에 이름 그대로 쓴다
enum class ResultNotice {
    IMMEDIATE, // 바로 알림: 표시하는 즉시 발표된다
    BATCH, // 한꺼번에 발표: 표시해 두고 "결과 발표"를 누르면 반영한다
}

// 단계 하나에 호스트가 정한 결과. announcedAt이 null이면 아직 발표 전의 표시다(고칠 수 있다)
data class StageResult(
    val stageKey: UUID,
    val outcome: StageOutcome,
    val markedBy: UserId?,
    val markedAt: OffsetDateTime,
    val announcedAt: OffsetDateTime?,
)

// 신청의 선발 자리: 그 사람의 단계, 지금 단계(대기일 때), 불합격한 단계(거절됐고 단계 결과로 끝났을 때), 지금 단계에 해 둔 발표 전 표시
data class SelectionPosition(
    val stages: List<DecisionStage>,
    val current: DecisionStage?,
    val failed: DecisionStage?,
    val mark: StageResult?,
) {
    val last: Boolean get() = current != null && current == stages.lastOrNull()

    // 지금 단계 다음 단계(마지막이면 null)
    val nextStage: DecisionStage? get() = current?.let { stages.getOrNull(stages.indexOf(it) + 1) }
}

// 발표 하나의 결과: 다음 단계로 넘어감(next), 확정, 거절
enum class AnnouncementOutcome { ADVANCED, CONFIRMED, REJECTED }

// 그 사람(고른 구분 trackIds)이 거칠 단계(순서대로)
fun Activity.decisionStages(trackIds: Collection<TrackId>): List<DecisionStage> {
    val single = listOf(DecisionStage(id, null, null))
    if (stages.isEmpty()) return single
    val defined = stages.map { it.id }.toSet()
    return resolve(trackIds).stages.filter { it.id in defined }.map { DecisionStage(it.id, it.id, it.name) }
        .ifEmpty { single }
}

// 지금 선발 자리. 신청이 아니면 null
fun Participation.position(activity: Activity): SelectionPosition? {
    val application = application ?: return null
    val stages = activity.decisionStages(trackIds)
    val announced = application.results.filter { it.announcedAt != null }.associateBy { it.stageKey }
    // 발표한 합격을 지나 처음 만나는 단계: 결과가 없으면 지금 단계, 불합격이면 끝난 단계
    val reached = stages.firstOrNull { announced[it.key]?.outcome != StageOutcome.PASSED }
    var current = reached?.takeIf { announced[it.key] == null }
    var failed = reached?.takeIf { announced[it.key]?.outcome == StageOutcome.FAILED }
    // 참여 확인 요청(지난 참여)은 선발 단계에 서지 않는다: 표시 · 발표의 대상이 아니다
    if (application.status != ApprovalStatus.PENDING || application.confirmationRequest) current = null
    if (application.status != ApprovalStatus.REJECTED) failed = null
    val mark = current?.let { stage ->
        application.results.firstOrNull {
            it.stageKey == stage.key &&
                it.announcedAt == null
        }
    }
    return SelectionPosition(stages, current, failed, mark)
}

/**
 * 지금 단계에 합격 · 불합격을 표시하거나(outcome) 지운다(null). 발표 전의 표시라 지원자에게 보이지 않고 얼마든지 바꿀 수 있다.
 * @throws ConflictException 대기 중인 신청이 아니거나 그 단계가 지원자의 지금 단계가 아닐 때(NOT_AT_STAGE)
 */
@Throws(ConflictException::class)
fun Participation.mark(
    activity: Activity,
    stageKey: UUID,
    outcome: StageOutcome?,
    by: UserId,
    at: OffsetDateTime,
): Participation {
    val application = checkNotNull(application) { "신청이 아닌 기록" }
    val position = checkNotNull(position(activity))
    if (position.current?.key != stageKey) {
        throw ConflictException(
            "그 단계에 있는 지원자가 아닙니다",
            "Not at stage: $activityId $userId $stageKey",
            "NOT_AT_STAGE",
        )
    }
    val others = application.results.filter { it.stageKey != stageKey }
    val marked = outcome?.let { listOf(StageResult(stageKey, it, by, at, null)) }.orEmpty()
    return copy(application = application.copy(results = others + marked))
}

/**
 * 지금 단계에 해 둔 표시를 발표한다. 합격이면 다음 단계로(마지막 단계였다면 확정), 불합격이면 거절이다. 표시가 없으면 null(그 단계에 남는다).
 * 정원은 부르는 쪽(application)이 확정되는 수를 모아 본다.
 */
fun Participation.announce(activity: Activity, stageKey: UUID, by: UserId, at: OffsetDateTime): Announced? {
    val application = application ?: return null
    val position = position(activity) ?: return null
    val mark = position.mark?.takeIf { position.current?.key == stageKey } ?: return null
    val results = application.results.map { if (it == mark) it.copy(announcedAt = at) else it }
    val outcome = when {
        mark.outcome == StageOutcome.FAILED -> AnnouncementOutcome.REJECTED
        position.last -> AnnouncementOutcome.CONFIRMED
        else -> AnnouncementOutcome.ADVANCED
    }
    val status = when (outcome) {
        AnnouncementOutcome.REJECTED -> ApprovalStatus.REJECTED
        AnnouncementOutcome.CONFIRMED -> ApprovalStatus.APPROVED
        AnnouncementOutcome.ADVANCED -> ApprovalStatus.PENDING
    }
    val decided = status != ApprovalStatus.PENDING
    val announced = copy(
        application = application.copy(
            status = status,
            decidedBy = if (decided) by else application.decidedBy,
            decidedAt = if (decided) at else application.decidedAt,
            results = results,
        ),
    )
    return Announced(announced, outcome, position.current!!, position.nextStage)
}

// 발표 하나: 바뀐 기록, 결과, 발표한 단계, 넘어간 다음 단계(ADVANCED일 때)
data class Announced(
    val participation: Participation,
    val outcome: AnnouncementOutcome,
    val stage: DecisionStage,
    val next: DecisionStage?,
)
