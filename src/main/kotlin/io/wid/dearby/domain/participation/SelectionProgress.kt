package io.wid.dearby.domain.participation

import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.ResolvedActivity
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.SelectionStage
import io.wid.dearby.domain.activity.StatusKind
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.UUID

// 선발 과정에서 내 자리(docs/api/participation.md "선발 과정 selection", 계약 "선발 단계"의 진행 막대와 날짜 목록).
// 고른 구분으로 해석한 선발 일정을 단계로 묶은 것(ResolvedActivity.stages)에 단계마다 내 상태를 붙인다. 저장하지 않고 ParticipationState와
// 같은 기록 · 같은 시각으로 계산한다. 지원함이 아니면(찜 · 캘린더에만) 단계만 있고 상태는 모두 null이다
data class SelectionProgress(
    val stages: List<StageProgress>,
    val currentStageId: UUID?, // 지금 단계(StageStatus.CURRENT인 단계의 id). 없으면 null
    val awaitingResult: Boolean, // 지금 단계의 진행 일정이 모두 지나 발표만 남았는지("결과를 기다리고 있어요")
    val next: StageDate?, // 지금 단계에서 다음에 올 날짜: 아직 지나지 않은 첫 진행 일정, 없으면 발표. 날짜를 모르면 null
) {
    companion object {
        fun of(
            resolved: ResolvedActivity,
            participation: Participation,
            selectionStatus: SelectionStatus?,
            records: Map<ScheduleId, RecordedStatus>,
            currentScheduleId: ScheduleId?,
            now: LocalDateTime,
            position: SelectionPosition? = null,
        ): SelectionProgress {
            val stages = resolved.stages
            // 확인을 기다리는 참여 확인 요청은 선발 과정에 서지 않는다(단계만, 상태 없음)
            if (outOfSelection(participation)) {
                return SelectionProgress(stages.map { StageProgress(it, null) }, null, false, null)
            }
            val kinds = stages.map { records[it.announcement?.id]?.option?.kind }
            // 앱 참여 신청(#117)에서 호스트가 단계마다 발표한 결과(선발 결과 발표)가 있으면 그것으로 지금 · 불합격 단계를 정한다
            val failed = position?.failed?.stageId?.let { id -> stages.indexOfFirst { it.id == id } }
                ?: kinds.indexOf(StatusKind.FAILED)
            val current = currentIndex(stages, participation, selectionStatus, currentScheduleId, now, position)
            // 지금 단계가 없으면: 모두 지났으면(DONE) 전부 통과, 그 밖에는 통과를 남긴 마지막 단계까지만 통과
            val passedUntil = when {
                current >= 0 -> current
                selectionStatus == SelectionStatus.DONE -> stages.size
                failed >= 0 && position?.failed != null -> failed
                else -> kinds.lastIndexOf(StatusKind.PASSED) + 1
            }
            val progress = stages.mapIndexed { index, stage ->
                StageProgress(stage, statusOf(index, failed, current, passedUntil))
            }
            val stage = stages.getOrNull(current)
            val pending = stage?.steps?.firstOrNull { !it.isOver(now) }
            return SelectionProgress(
                stages = progress,
                currentStageId = stage?.id,
                awaitingResult = stage?.announcement != null && pending == null,
                next = stage?.let {
                    pending?.let { step -> dateOf(step, StageDateKind.STEP) }
                        ?: it.announcement?.let { announcement -> dateOf(announcement, StageDateKind.ANNOUNCEMENT) }
                },
            )
        }

        // 지금 단계의 자리(없으면 -1). 앱 참여 신청에서 호스트가 발표한 결과로 정한 지금 단계가 있으면 그것, 단계가 하나뿐인 앱 참여 신청의
        // 대기는 단계 기록이 없어 날짜로 본다(지나지 않은 일정이 있는 첫 단계), 본인 기록은 남은 첫 선발 일정이 든 단계다
        private fun currentIndex(
            stages: List<SelectionStage>,
            participation: Participation,
            selectionStatus: SelectionStatus?,
            currentScheduleId: ScheduleId?,
            now: LocalDateTime,
            position: SelectionPosition?,
        ): Int {
            val decided = position?.current?.stageId
            return when {
                selectionStatus != SelectionStatus.REMAINING -> -1

                decided != null -> stages.indexOfFirst { it.id == decided }

                participation.application != null -> stages.indexOfFirst { stage ->
                    stage.schedules.any { !it.isOver(now) }
                }

                else -> stages.indexOfFirst { stage -> stage.schedules.any { it.id == currentScheduleId } }
            }
        }

        // 내 상태를 붙이지 않는 기록: 지원함이 아님(찜 · 캘린더에만), 확인을 기다리는 참여 확인 요청
        private fun outOfSelection(participation: Participation): Boolean =
            participation.saveType != SaveType.APPLIED || participation.application?.pendingConfirmation == true

        private fun statusOf(index: Int, failed: Int, current: Int, passedUntil: Int): StageStatus = when {
            index == failed -> StageStatus.FAILED
            failed in 0..<index -> StageStatus.UPCOMING
            index == current -> StageStatus.CURRENT
            index < passedUntil -> StageStatus.PASSED
            else -> StageStatus.UPCOMING
        }

        private fun dateOf(schedule: Schedule, kind: StageDateKind): StageDate? =
            schedule.from?.let { StageDate(kind, schedule.id, it) }

        // 지난 일정인지. 날짜를 모르는(글자 날짜) 진행 일정은 지난 것으로 본다(기다릴 날짜가 없다). 시각을 모르면 그날 끝까지
        private fun Schedule.isOver(now: LocalDateTime): Boolean =
            (to ?: from)?.let { now > it.date.atTime(it.time ?: LocalTime.MAX) } ?: true
    }
}

// 단계 하나와 내 상태(지원함이 아니면 null)
data class StageProgress(val stage: SelectionStage, val status: StageStatus?)

enum class StageStatus {
    PASSED, // 지나간 단계: 통과를 남겼거나(뒤 단계를 통과했으면 앞 단계도) 발표가 없는 단계의 날짜가 지났다
    CURRENT, // 지금 단계
    UPCOMING, // 아직 오지 않은 단계. 탈락한 뒤의 단계도 이 값이다(화면이 흐리게 둔다)
    FAILED, // 탈락을 남긴 단계
}

// 지금 단계에서 다음에 올 날짜: 진행 일정(STEP)이나 발표(ANNOUNCEMENT), 그 일정의 id와 시작
data class StageDate(val kind: StageDateKind, val scheduleId: ScheduleId, val at: Moment)

enum class StageDateKind { STEP, ANNOUNCEMENT }
