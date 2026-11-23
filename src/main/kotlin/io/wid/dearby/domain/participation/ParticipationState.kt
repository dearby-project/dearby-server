package io.wid.dearby.domain.participation

import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.LinkViewer
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.activity.Occurrence
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.activity.ResolvedActivity
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.activity.StatusKind
import io.wid.dearby.domain.activity.StatusOption
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

// 내 활동의 지금 상태(docs/api/participation.md "계산하는 것"). 저장하지 않고 참가 기록, 고른 구분으로 해석한 활동, 지금 시각으로 정한다.
// 홈·내 활동·프로필이 함께 쓰는 기준이고 뒤 이슈(알림·위젯·캘린더 피드)도 이 값을 쓴다. 모두 사용자가 남긴 기록에서 나온 값이지
// 주최 측이 확인한 것이 아니다. now는 서울 벽시계 시각을 분까지 자른 값이고 application이 넘긴다(모집 상태와 같다)
data class ParticipationState(
    val resolved: ResolvedActivity,
    val records: Map<ScheduleId, RecordedStatus>, // 해석된 일정에 붙은 기록만(해석 결과에 없는 일정의 기록은 뺀다). 지원함일 때만
    val status: ParticipationStatus?, // 캘린더에만 넣은 활동은 내 활동이 아니라 null
    val selectionStatus: SelectionStatus?, // 지원함일 때만
    val endReason: EndReason?, // status가 ENDED일 때만
    val currentStageId: ScheduleId?, // 남은 선발 단계 가운데 첫 단계(status가 SELECTING일 때만, 남은 단계가 없으면 null)
    val next: NextEvent?, // 지나지 않은 것 가운데 가장 이른 일정. ENDED면 null
    val date: LocalDate, // 참여 이력에서 이 활동이 놓이는 날짜
    val selection: SelectionProgress, // 선발 단계로 묶은 선발 일정과 단계마다 내 상태(진행 막대 · 날짜 목록)
) {
    // 참가자인지: 지원함으로 담았고 선발 단계가 없거나 모두 통과로 남겼다(화면 상태로는 대기 중·참여 중·기간이 끝난 끝남).
    // 앱 참여 활동(#117)은 개설자가 승인한 사람이다(승인은 주최 측 확인이다).
    // 찜·캘린더에만·선발 중·탈락은 아니다. 참여 확정은 사용자가 남긴 단계 결과에서 나온 것이고 주최 측 확인이 아니다
    val participant: Boolean get() = selectionStatus == SelectionStatus.DONE

    // 이 기록의 주인이 그 활동의 접속 링크를 어디까지 보는지(고칠 권한은 보지 않는다, ParticipationService.linkViewer):
    // 확정된 참가자는 자기 구분 항목이 대상인 일정, 선발이 남은 지원자는 그 가운데 선발 일정만
    fun linkViewer(activity: Activity): LinkViewer {
        val tracks = resolved.tracks.map { it.id }
        return LinkViewer.of(
            activity,
            editor = false,
            participantTracks = tracks.takeIf { participant },
            applicantTracks = tracks.takeIf { selectionStatus == SelectionStatus.REMAINING },
        )
    }

    companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

        fun of(activity: Activity, participation: Participation, now: LocalDateTime): ParticipationState {
            val resolved = activity.resolve(participation.trackIds)
            val selection = selection(activity, resolved, participation, now)
            val awaiting = participation.application?.pendingConfirmation == true
            val status = if (participation.saveType == SaveType.APPLIED && awaiting) {
                ParticipationStatus.AWAITING_CONFIRMATION
            } else {
                status(participation.saveType, selection.status, resolved.period, now)
            }
            val endReason = when {
                status != ParticipationStatus.ENDED -> null
                selection.status == SelectionStatus.FAILED -> EndReason.FAILED
                else -> EndReason.PERIOD_OVER
            }
            val (upcoming, past) = events(activity, resolved, now.toLocalDate()).partition { now <= it.end }
            val next = upcoming.takeIf { status != ParticipationStatus.ENDED }?.minByOrNull { it.start }
            val currentStageId = selection.remaining.firstOrNull()?.id?.takeIf {
                status == ParticipationStatus.SELECTING
            }
            return ParticipationState(
                resolved = resolved,
                records = selection.records,
                status = status,
                selectionStatus = selection.status,
                endReason = endReason,
                currentStageId = currentStageId,
                next = next?.let { NextEvent(it.type, it.scheduleId, it.at) },
                date = selection.failedDate.takeIf { endReason == EndReason.FAILED }
                    ?: periodDate(status, endReason, resolved.period)
                    // 확인을 기다리는 참여 확인 요청은 참가한 활동처럼 활동 시작일(모르면 끝)
                    ?: (resolved.period.from ?: resolved.period.to)?.date?.takeIf { awaiting }
                    ?: next?.at?.date
                    // 다음 일정이 없으면 가장 최근에 지난 일정의 날짜, 날짜가 하나도 없는 활동은 담은 날
                    ?: past.maxByOrNull { it.end }?.at?.date
                    ?: participation.savedAt.seoulDate(),
                // 끝난 활동(탈락 · 기간이 끝남)에는 지금 단계가 없다(currentStageId가 null이다)
                selection = SelectionProgress.of(
                    resolved,
                    participation,
                    selection.status,
                    selection.records,
                    currentStageId,
                    now,
                    participation.position(activity),
                ),
            )
        }

        // 선발 단계(해석된 일정 가운데 선발 과정, 그 순서)와 거기에 남긴 기록으로 본 진행. 지원함이 아니면 기록을 보지 않는다
        private fun selection(
            activity: Activity,
            resolved: ResolvedActivity,
            participation: Participation,
            now: LocalDateTime,
        ): Selection {
            val application = participation.application
            return when {
                participation.saveType != SaveType.APPLIED -> Selection(emptyMap(), emptyList(), null, null)

                application != null -> decided(application)

                // "참여했어요"(지난 활동 추가)는 본인 기록의 참가 확정이다: 남긴 단계 결과와 관계없이 남은 선발 단계가 없다
                participation.attendedAt != null ->
                    Selection(records(resolved, participation), emptyList(), SelectionStatus.DONE, null)

                else -> recorded(activity, resolved, participation, now)
            }
        }

        // 앱 참여 신청(#117)은 단계 기록이 아니라 개설자의 결정이 정한다: 대기는 선발 중, 승인은 남은 단계 없음(참가자), 거절은 탈락
        private fun decided(application: Application): Selection {
            val status = when (application.status) {
                ApprovalStatus.PENDING -> SelectionStatus.REMAINING
                ApprovalStatus.APPROVED -> SelectionStatus.DONE
                ApprovalStatus.REJECTED -> SelectionStatus.FAILED
            }
            val rejectedDate = application.decidedAt?.seoulDate()?.takeIf { status == SelectionStatus.FAILED }
            return Selection(emptyMap(), emptyList(), status, rejectedDate)
        }

        // 본인 기록(바깥 신청)의 지원함: 남긴 단계 기록으로 본 진행
        private fun recorded(
            activity: Activity,
            resolved: ResolvedActivity,
            participation: Participation,
            now: LocalDateTime,
        ): Selection {
            val records = records(resolved, participation)
            val stages = resolved.schedules.filter { it.isSelection() }
            val failed = stages.firstOrNull { records[it.id]?.option?.kind == StatusKind.FAILED }
            val remaining = remaining(stages, records, now)
            // 결과를 남기지 않았으면 끝나지 않는다(날짜만으로 참가자가 되지 않는다). 남은 단계가 없다는 것은 마지막 묻는 단계에 통과를
            // 남겼다는 뜻이다. 묻는 단계가 하나도 없는 선발, 고르지 않은 묶음에 선발 일정을 더하는 항목이 있는 활동은 통과를 남길 단계가
            // 정해지지 않아 선발 중으로 남는다
            val status = when {
                failed != null -> SelectionStatus.FAILED
                remaining.isNotEmpty() -> SelectionStatus.REMAINING
                stages.isNotEmpty() && stages.none { it.asksResult() } -> SelectionStatus.REMAINING
                unchosenSelection(activity, resolved) -> SelectionStatus.REMAINING
                else -> SelectionStatus.DONE
            }
            // 탈락으로 남긴 단계의 날짜. 그 날짜가 남긴 날보다 뒤이거나(결과를 미리 안 경우) 글자 날짜만 있는 단계면 남긴 날
            val failedDate = failed?.let { stage ->
                val recorded = records.getValue(stage.id).recordedAt.seoulDate()
                stage.from?.date?.takeIf { it < recorded } ?: recorded
            }
            return Selection(records, remaining, status, failedDate)
        }

        // 참여 중이거나 활동 기간이 끝난 활동의 참여 이력 날짜: 활동 시작일. 시작을 모르고 끝만 아는 활동은 끝 날짜. 그 밖에는 null
        private fun periodDate(status: ParticipationStatus?, endReason: EndReason?, period: MomentRange): LocalDate? =
            (period.from ?: period.to)?.date
                ?.takeIf { status == ParticipationStatus.PARTICIPATING || endReason == EndReason.PERIOD_OVER }

        // 화면 상태. 탈락으로 남겼거나 활동 기간이 끝났으면 끝남이고, 지원함은 남은 선발 단계가 없어야 대기 중·참여 중이 된다:
        // 결과를 남기지 않은 활동을 기간이 시작됐다고 참여 중으로 올리지 않는다. 기간의 끝을 모르면 끝나지 않는다
        private fun status(
            saveType: SaveType,
            selectionStatus: SelectionStatus?,
            period: MomentRange,
            now: LocalDateTime,
        ): ParticipationStatus? {
            val started = period.from?.let { now >= it.start() } == true
            val over = period.to?.let { now > it.end() } == true
            return when {
                saveType == SaveType.CALENDAR_ONLY -> null
                selectionStatus == SelectionStatus.FAILED || over -> ParticipationStatus.ENDED
                saveType == SaveType.BOOKMARKED -> ParticipationStatus.BOOKMARKED
                selectionStatus == SelectionStatus.REMAINING -> ParticipationStatus.SELECTING
                started -> ParticipationStatus.PARTICIPATING
                else -> ParticipationStatus.WAITING
            }
        }

        // 해석된 일정에 붙은 기록. 선택지는 그 일정의 것만 인정한다(고른 선택지는 지우거나 다른 일정으로 옮길 수 없으므로 늘 찾는다)
        private fun records(resolved: ResolvedActivity, participation: Participation): Map<ScheduleId, RecordedStatus> {
            val byId = participation.records.associateBy { it.scheduleId }
            return resolved.schedules.mapNotNull { schedule ->
                val record = byId[schedule.id] ?: return@mapNotNull null
                val option = schedule.statusOptions.firstOrNull { it.id == record.statusOptionId }
                option?.let { schedule.id to RecordedStatus(it, record.recordedAt) }
            }.toMap()
        }

        // 남은 선발 단계: 마지막으로 통과(PASSED)를 남긴 단계 뒤의 단계 가운데 아직 지나가지 않은 것.
        // 묻는 단계(PASSED 선택지가 있다)는 사용자가 통과를 남겨야 지나간다(그 밖의 기록 OTHER도 남은 단계다).
        // 묻지 않는 단계(시험 날·설명회)는 기록과 관계없이 날짜로 지나간다: 날짜가 지났거나 글자 날짜만 있으면 남은 단계가 아니다
        // (OTHER 선택지만 있는 단계에 남긴 기록이 단계를 영영 붙잡지 않게 한다. FAILED는 따로 본다)
        private fun remaining(
            stages: List<Schedule>,
            records: Map<ScheduleId, RecordedStatus>,
            now: LocalDateTime,
        ): List<Schedule> {
            val lastPassed = stages.indexOfLast { records[it.id]?.option?.kind == StatusKind.PASSED }
            return stages.drop(lastPassed + 1).filter { stage ->
                stage.asksResult() || (stage.from != null && now <= (stage.to ?: stage.from).end())
            }
        }

        // 고르지 않은 묶음 가운데 선발 일정이 든 일정그룹에 붙인 항목이 있는 묶음이 있는지(고르기 전에는 선발 단계를 알 수 없다)
        private fun unchosenSelection(activity: Activity, resolved: ResolvedActivity): Boolean =
            activity.choiceGroups(selectionOnly = true).any { group -> group.tracks.none { it in resolved.tracks } }

        // 결과를 묻는 단계인지: 통과로 남길 선택지가 있다(시안 ㉖ "그 단계에 PASSED 종류 상태가 없으면 묻지 않습니다")
        private fun Schedule.asksResult(): Boolean = statusOptions.any { it.kind == StatusKind.PASSED }

        private fun Schedule.isSelection(): Boolean = phase == SchedulePhase.SELECTION

        // 다음 일정의 후보를 이른 순서로: 모집 시작·마감, 날짜가 있는 해석된 일정, 활동 시작·끝. 같은 순간이면 이 차례가 앞선다.
        // 개설자가 모집을 닫은 활동(#117)은 모집 시작·마감을 내지 않는다(모집 상태가 CLOSED인데 "모집 마감"이 다음 일정이 되지 않게)
        private fun events(activity: Activity, resolved: ResolvedActivity, today: LocalDate): List<Event> {
            val recruitment = if (activity.closedAt != null) MomentRange.UNKNOWN else activity.recruitment
            val period = resolved.period
            return listOfNotNull(
                recruitment.from?.let {
                    Event(NextEventType.RECRUITMENT_START, null, it, it.start(), it.beforeStart())
                },
                recruitment.to?.let { Event(NextEventType.RECRUITMENT_END, null, it, it.end(), it.end()) },
            ) + resolved.schedules.flatMap { schedule ->
                dated(schedule, today).map {
                    Event(NextEventType.SCHEDULE, schedule.id, it.from, it.from.start(), (it.to ?: it.from).end())
                }
            } + listOfNotNull(
                period.from?.let { Event(NextEventType.PERIOD_START, null, it, it.start(), it.beforeStart()) },
                period.to?.let { Event(NextEventType.PERIOD_END, null, it, it.end(), it.end()) },
            )
        }

        // 일정의 후보 회차. 반복 일정은 지난 1년 안의 마지막 회차(지난 일정의 날짜)와 오늘 끝나지 않은 첫 두 회차다(오늘 회차는
        // 분 단위로 이미 끝났을 수 있다). 회차가 하나도 없으면 첫 회차(건너뛸 날은 뺀다)를 낸다(다 지난 반복). 반복이 없으면 일정 그대로다
        private fun dated(schedule: Schedule, today: LocalDate): List<Occurrence> {
            val start = schedule.from ?: return emptyList()
            if (schedule.repeat == null) return listOf(Occurrence(start, schedule.to))
            val last = schedule.occurrences(today.minusYears(1))
                .takeWhile { (it.to ?: it.from).date < today }
                .lastOrNull()
            return (listOfNotNull(last) + schedule.occurrences(today).take(2))
                .ifEmpty { schedule.occurrences(start.date).take(1).toList() }
        }

        // 시각을 모르면 시작은 그날 00:00, 끝은 그날 23:59로 본다(모집 상태와 같다)
        private fun Moment.start(): LocalDateTime = date.atTime(time ?: RecruitmentStatus.UNKNOWN_START)

        private fun Moment.end(): LocalDateTime = date.atTime(time ?: RecruitmentStatus.UNKNOWN_END)

        // 시작(모집 시작·활동 시작)은 그 분이 되면 지난 것이다: 그 분부터 모집 중·참여 중이므로 다음 일정에서 빠진다
        private fun Moment.beforeStart(): LocalDateTime = start().minusMinutes(1)

        private fun OffsetDateTime.seoulDate(): LocalDate = atZoneSameInstant(SEOUL).toLocalDate()
    }

    private class Selection(
        val records: Map<ScheduleId, RecordedStatus>,
        val remaining: List<Schedule>,
        val status: SelectionStatus?,
        val failedDate: LocalDate?,
    )

    // 후보 하나: 시작 순간(이른 순서를 정한다)과 끝 순간(그 분까지는 지나지 않은 것으로 본다)
    private data class Event(
        val type: NextEventType,
        val scheduleId: ScheduleId?,
        val at: Moment,
        val start: LocalDateTime,
        val end: LocalDateTime,
    )
}

// 내 활동의 화면 상태(시안 ①의 상태 글리프). 사용자가 남긴 기록과 날짜로 정한 것이다
enum class ParticipationStatus {
    PARTICIPATING, // 참여 중: 남은 선발 단계가 없고 활동 기간이 시작됐다
    WAITING, // 대기 중: 남은 선발 단계가 없고 활동 기간이 시작되지 않았다
    SELECTING, // 선발 중: 선발 단계가 남았다

    // 확인 기다리는 중: 호스트가 연 활동에 "참여했어요"로 낸 참여 확인 요청이 대기 중이다(지난 활동 추가). 선발 중과 섞지 않는다
    AWAITING_CONFIRMATION,
    BOOKMARKED, // 찜
    ENDED, // 끝남: 탈락으로 남겼거나 활동 기간이 끝났다
}

// 지원함으로 담은 활동의 선발 단계가 어디까지 왔는지(사용자의 기록 기준)
enum class SelectionStatus {
    REMAINING, // 선발 단계가 남았다
    DONE, // 남은 선발 단계가 없다(선발 단계가 아예 없는 활동도)
    FAILED, // 탈락으로 남긴 단계가 있다
}

// 끝난 까닭
enum class EndReason {
    FAILED, // 탈락으로 남겼다(그 기록을 지우면 되돌아간다)
    PERIOD_OVER, // 활동 기간이 끝났다
}

// 다음 일정: 무엇이(type, 일정이면 그 id) 언제(at)
data class NextEvent(val type: NextEventType, val scheduleId: ScheduleId?, val at: Moment)

enum class NextEventType {
    RECRUITMENT_START, // 모집 시작
    RECRUITMENT_END, // 모집 마감
    SCHEDULE, // 해석된 일정 하나(scheduleId)
    PERIOD_START, // 활동 시작
    PERIOD_END, // 활동 끝
}

// 단계에 남긴 기록: 고른 선택지와 남긴 시각
data class RecordedStatus(val option: StatusOption, val recordedAt: OffsetDateTime)
